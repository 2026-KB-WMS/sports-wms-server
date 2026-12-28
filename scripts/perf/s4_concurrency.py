#!/usr/bin/env python3
"""S4 동시성 정합성 실행 (docs/scenario/performance.md S4, 4-1 ~ 4-16).

서버 API만 호출한다. 경합마다 새 재고·발주를 만들고, 같은 순간에 요청 N건을 보낸 뒤
상태와 수량이 맞는지 확인한다. 모든 시나리오 끝에 DB의 데드락 누적 건수(information_schema.INNODB_METRICS
lock_deadlocks)를 시나리오별로 기록한다. k6 대신 파이썬 스레드로 보낸다(레포 스크립트가 모두 파이썬이고 별도 설치가 필요 없다).

사용법 (서버가 떠 있고 본사 관리자가 있어야 한다. 데이터가 쌓이므로 개발용 DB가 아닌 실험용 DB를 쓴다)
    python scripts/perf/s4_concurrency.py --base-url http://localhost:8081 --label after
    python scripts/perf/s4_concurrency.py --only 4-7,4-9 --rounds 10

--db-container가 있으면(기본 wms-db) docker exec로 데드락 건수를 읽는다. 없으면 그 칸은 비운다.
"""
import argparse
import io
import json
import os
import re
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request
from collections import Counter
from contextlib import redirect_stdout
from datetime import datetime, timedelta

sys.dont_write_bytecode = True
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), '..'))
import seed_mock_data as base  # noqa: E402
from seed_mock_data import items_of, pw  # noqa: E402

SEOUL = '서울 물류센터'
# 서버가 지난 시각을 거부하므로 실행 시각 기준으로 만든다
DELIVERY_AT = (datetime.now() + timedelta(days=3)).strftime('%Y-%m-%dT%H:%M:%S')


def log(msg):
    print(msg, flush=True)


class Client:
    """상태 코드와 errorCode를 함께 돌려주는 호출기. 연결 오류·타임아웃은 상태 0으로 센다."""

    def __init__(self, base_url):
        self.base = base_url.rstrip('/') + '/api/v1'

    def request(self, method, path, body=None, token=None, timeout=70):
        headers = {'Content-Type': 'application/json; charset=utf-8'}
        if token:
            headers['Authorization'] = 'Bearer ' + token
        data = json.dumps(body, ensure_ascii=False).encode('utf-8') if body is not None else None
        req = urllib.request.Request(self.base + path, data=data, method=method, headers=headers)
        try:
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                payload = json.loads(resp.read().decode('utf-8') or '{}')
                return resp.status, payload.get('data'), None
        except urllib.error.HTTPError as e:
            payload = json.loads(e.read().decode('utf-8') or '{}')
            return e.code, None, payload.get('errorCode')
        except Exception as e:  # noqa: BLE001
            return 0, None, type(e).__name__

    def ok(self, method, path, body=None, token=None):
        status, data, code = self.request(method, path, body, token)
        if status >= 300 or status == 0:
            raise RuntimeError('%s %s -> %s %s' % (method, path, status, code))
        return data


def fire(calls):
    """호출(함수) 목록을 같은 순간에 시작시키고 (상태, errorCode) 목록을 입력 순서대로 돌려준다."""
    barrier = threading.Barrier(len(calls))
    results = [None] * len(calls)

    def run(i, call):
        barrier.wait()
        results[i] = call()

    threads = [threading.Thread(target=run, args=(i, c)) for i, c in enumerate(calls)]
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    return [(r[0], r[2]) for r in results]


def tally(results):
    counts = Counter('%s%s' % (s, '/' + c if c else '') for s, c in results)
    return dict(sorted(counts.items()))


class Env:
    def __init__(self, args):
        self.args = args
        self.client = Client(args.base_url)
        self.api = base.Api(args.base_url)
        self.ctx = {'lot_seq': args.lot_start, 'token': {}, 'warehouse': {}, 'sections': {}, 'skus': [],
                    'supplier': {}, 'store': {}, 'hq': None}
        self.sku_cursor = 0
        with redirect_stdout(io.StringIO()):
            self.ctx['hq'] = self.api.login(args.admin_id, args.admin_password)
            base.seed_masters(self.api, self.ctx)
        for login_id in ('manager01', 'owner01', 'owner02'):
            self.ctx['token'][login_id] = self.api.login(login_id, pw(login_id))
        self.hq = self.ctx['hq']
        self.manager = self.ctx['token']['manager01']
        self.owner = self.ctx['token']['owner01']
        self.warehouse_id = self.ctx['warehouse'][SEOUL]
        self.gangnam = self.ctx['store']['강남점']

    def next_sku(self):
        sku = self.ctx['skus'][self.sku_cursor % len(self.ctx['skus'])]['skuId']
        self.sku_cursor += 1
        return sku

    def stock(self, sku, qty):
        """발주 → 확정 → 입고 완료로 qty만큼 재고를 만들고 재고 행을 돌려준다."""
        po = base.request_order(self.api, self.ctx, 'manager01', SEOUL, [(sku, qty)], 'S4 재고 준비')
        orders = base.confirm_order(self.api, self.ctx, po)
        base.receive(self.api, self.ctx, 'manager01', SEOUL, orders[0]['supplierOrderId'])
        rows = items_of(self.api.get('/inventory/by-lot?skuId=%d&warehouseId=%d&size=100'
                                     % (sku, self.warehouse_id), self.manager))
        rows = [r for r in rows if r['qualityStatus'] == 'AVAILABLE']
        return max(rows, key=lambda r: r['inventoryLotId'])

    def inventory(self, inventory_lot_id, sku):
        rows = items_of(self.api.get('/inventory/by-lot?skuId=%d&warehouseId=%d&size=100'
                                     % (sku, self.warehouse_id), self.manager))
        return [r for r in rows if r['inventoryLotId'] == inventory_lot_id][0]

    def sku_total(self, sku):
        """SKU의 이 창고 재고 합계. 할당이 여러 로트로 나뉠 수 있어 합계로 확인한다."""
        rows = items_of(self.api.get('/inventory/by-lot?skuId=%d&warehouseId=%d&size=100'
                                     % (sku, self.warehouse_id), self.manager))
        return {k: sum(r[k] for r in rows) for k in ('onHandQuantity', 'allocatedQuantity', 'availableQuantity')}

    def store_order(self, sku, qty, owner=None):
        owner = owner or self.owner
        return self.api.post('/orders', {
            'storeId': self.gangnam, 'requestedDeliveryAt': DELIVERY_AT,
            'note': 'S4', 'lines': [{'skuId': sku, 'requestedQuantity': qty}]}, owner)['storeOrderId']

    def approve_assign(self, order_id):
        self.api.patch('/orders/%d/approve' % order_id, None, self.hq)
        self.api.post('/orders/assign', {'storeOrderId': order_id, 'warehouseId': self.warehouse_id,
                                         'reason': 'S4'}, self.hq)

    def order_status(self, order_id):
        return self.api.get('/orders/%d' % order_id, self.hq).get('status')


def deadlocks(args):
    if not args.db_container:
        return None
    root = base.read_env('MYSQL_ROOT_PASSWORD')
    out = subprocess.run(
        ['docker', 'exec', args.db_container, 'mysql', '-uroot', '-p' + root, '-N', '-e',
         "select count from information_schema.INNODB_METRICS where name='lock_deadlocks'"],
        capture_output=True, text=True)
    m = re.search(r'^\d+$', out.stdout, re.M)
    return int(m.group()) if m else None


# --------------------------------------------------------------------------------------
# 시나리오. 각 함수는 {'tally': 상태 집계, 'ok': bool, 'detail': 문자열}을 돌려준다.
# --------------------------------------------------------------------------------------
def s_4_1(env):
    """서로 다른 발주 20건이 같은 SKU에 수량 10씩 동시 할당 (가용 100)."""
    sku = env.next_sku()
    row = env.stock(sku, 100)
    orders = []
    for _ in range(20):
        oid = env.store_order(sku, 10)
        env.approve_assign(oid)
        orders.append(oid)
    results = fire([lambda o=o: env.client.request('POST', '/allocations', {'storeOrderId': o}, env.manager)
                    for o in orders])
    row = env.sku_total(sku)
    success = sum(1 for s, _ in results if 0 < s < 300)
    # 가용 100에 10씩이므로 정확히 10건이 성공하고, 나머지는 INSUFFICIENT_STOCK(409)이어야 한다.
    rejected = sum(1 for s, c in results if s == 409 and c == 'INSUFFICIENT_STOCK')
    ok = (row['allocatedQuantity'] <= row['onHandQuantity'] and row['availableQuantity'] >= 0
          and row['allocatedQuantity'] == 10 * success and success == 10 and rejected == 10)
    return {'tally': tally(results), 'ok': ok,
            'detail': '성공 %d건, 할당 %d / 보유 %d' % (success, row['allocatedQuantity'], row['onHandQuantity'])}


def s_4_2(env):
    """같은 발주의 할당 20건 동시 호출."""
    sku = env.next_sku()
    row = env.stock(sku, 100)
    oid = env.store_order(sku, 10)
    env.approve_assign(oid)
    results = fire([lambda: env.client.request('POST', '/allocations', {'storeOrderId': oid}, env.manager)
                    for _ in range(20)])
    row = env.sku_total(sku)
    success = sum(1 for s, _ in results if 0 < s < 300)
    return {'tally': tally(results), 'ok': success == 1 and row['allocatedQuantity'] == 10,
            'detail': '성공 %d건, 할당 %d (기대 10)' % (success, row['allocatedQuantity'])}


def s_4_3(env):
    """같은 입고의 완료 20건 동시 호출."""
    sku = env.next_sku()
    po = base.request_order(env.api, env.ctx, 'manager01', SEOUL, [(sku, 100)], 'S4 입고 완료 경합')
    so = base.confirm_order(env.api, env.ctx, po)[0]['supplierOrderId']
    inbound = base.receive(env.api, env.ctx, 'manager01', SEOUL, so, complete=False)
    results = fire([lambda: env.client.request('PATCH', '/inbounds/%d/complete' % inbound, None, env.manager)
                    for _ in range(20)])
    rows = items_of(env.api.get('/inventory/by-lot?skuId=%d&warehouseId=%d&size=100' % (sku, env.warehouse_id),
                                env.manager))
    on_hand = sum(r['onHandQuantity'] for r in rows)
    success = sum(1 for s, _ in results if 0 < s < 300)
    return {'tally': tally(results), 'ok': success == 1 and on_hand == 100,
            'detail': '성공 %d건, 재고 %d (기대 100)' % (success, on_hand)}


def s_4_4(env):
    """같은 재고의 조정 20건(같은 beforeQuantity) 동시 호출."""
    sku = env.next_sku()
    row = env.stock(sku, 100)
    before = row['onHandQuantity']
    results = fire([lambda i=i: env.client.request('POST', '/inventory/adjustments', {
        'inventoryLotId': row['inventoryLotId'], 'beforeQuantity': before, 'afterQuantity': before + 1 + i,
        'reason': 'S4 동시 조정'}, env.manager) for i in range(20)])
    after = env.inventory(row['inventoryLotId'], sku)['onHandQuantity']
    success = sum(1 for s, _ in results if 0 < s < 300)
    stale = sum(1 for s, c in results if s == 409 and c == 'STALE_QUANTITY')
    return {'tally': tally(results), 'ok': success == 1 and stale == 19 and before < after <= before + 20,
            'detail': '성공 %d건, STALE_QUANTITY %d건, 최종 %d' % (success, stale, after)}


def s_4_5(env):
    """같은 발주에 승인 5, 반려 5, 취소 5 동시 요청."""
    sku = env.next_sku()
    oid = env.store_order(sku, 1)
    owner = env.owner
    calls = []
    for _ in range(5):
        calls.append(lambda: env.client.request('PATCH', '/orders/%d/approve' % oid, None, env.hq))
        calls.append(lambda: env.client.request('PATCH', '/orders/%d/reject' % oid, {'reason': 'S4'}, env.hq))
        calls.append(lambda: env.client.request('PATCH', '/orders/%d/cancel' % oid, {'reason': 'S4'}, owner))
    results = fire(calls)
    success = sum(1 for s, _ in results if 0 < s < 300)
    status = env.order_status(oid)
    return {'tally': tally(results), 'ok': success == 1 and status in ('APPROVED', 'REJECTED', 'CANCELED'),
            'detail': '성공 %d건, 최종 상태 %s' % (success, status)}


def prepare_outbounds(env, sku, count):
    """같은 SKU 1개씩 요청하는 발주 count건을 할당·출고 생성·피킹 시작까지 만들고 (출고ID, 라인) 목록을 돌려준다."""
    outbounds = []
    for _ in range(count):
        oid = env.store_order(sku, 1)
        env.approve_assign(oid)
        env.api.post('/allocations', {'storeOrderId': oid}, env.manager)
        ob = env.api.post('/outbounds', {'storeOrderId': oid, 'note': 'S4'}, env.manager)['outboundId']
        env.api.patch('/outbounds/%d/picking/start' % ob, None, env.manager)
        detail = env.api.get('/outbounds/%d/details' % ob, env.manager)
        lines = [{'outboundLineId': it['outboundLineId'],
                  'pickedQuantity': it.get('allocatedQuantity') or it.get('requestedQuantity')}
                 for it in detail['items']]
        outbounds.append((ob, lines))
    return outbounds


def s_4_7(env):
    """같은 재고에서 출고 20건의 피킹 완료(ship)를 동시에 호출."""
    sku = env.next_sku()
    row = env.stock(sku, 100)
    outbounds = prepare_outbounds(env, sku, 20)
    results = fire([lambda ob=ob, lines=lines: env.client.request(
        'PATCH', '/outbounds/%d/picking/complete' % ob, {'lines': lines}, env.manager) for ob, lines in outbounds])
    row = env.sku_total(sku)
    success = sum(1 for s, _ in results if 0 < s < 300)
    return {'tally': tally(results), 'ok': success == 20 and row['onHandQuantity'] == 80
            and row['allocatedQuantity'] == 0,
            'detail': '성공 %d건, 보유 %d (기대 80), 할당 %d (기대 0)'
                      % (success, row['onHandQuantity'], row['allocatedQuantity'])}


def s_4_8(env):
    """같은 재고에서 피킹 완료와 재고 조정을 라운드마다 동시에 호출 (--rounds 라운드)."""
    rounds = env.args.rounds
    sku = env.next_sku()
    row = env.stock(sku, 1000)
    outbounds = prepare_outbounds(env, sku, rounds)
    total = Counter()
    for ob, lines in outbounds:
        current = env.inventory(row['inventoryLotId'], sku)['onHandQuantity']
        results = fire([
            lambda: env.client.request('PATCH', '/outbounds/%d/picking/complete' % ob, {'lines': lines}, env.manager),
            lambda: env.client.request('POST', '/inventory/adjustments', {
                'inventoryLotId': row['inventoryLotId'], 'beforeQuantity': current, 'afterQuantity': current + 1,
                'reason': 'S4 피킹 교차'}, env.manager)])
        total.update(tally(results))
    bad = {k: v for k, v in total.items() if not (k.startswith('200') or k.startswith('201') or k == '409/STALE_QUANTITY')}
    final = env.sku_total(sku)
    return {'tally': dict(sorted(total.items())), 'ok': not bad and final['allocatedQuantity'] == 0,
            'detail': '%d라운드, 비정상 응답 %s, 최종 할당 %d' % (rounds, bad or '없음', final['allocatedQuantity'])}


def s_4_9(env):
    """같은 공급처 발주서에 입고 등록 5건과 발주 취소 5건을 동시에 호출 (--rounds 라운드)."""
    rounds = env.args.rounds
    violations = 0
    total = Counter()
    sku = env.next_sku()
    for _ in range(rounds):
        po = base.request_order(env.api, env.ctx, 'manager01', SEOUL, [(sku, 10)], 'S4 입고 등록 vs 취소')
        so = base.confirm_order(env.api, env.ctx, po)[0]['supplierOrderId']
        calls = []
        for _ in range(5):
            calls.append(lambda: env.client.request('POST', '/inbounds', {
                'supplierOrderId': so, 'arrivedAt': '2026-11-16T09:00:00', 'note': 'S4'}, env.manager))
            calls.append(lambda: env.client.request('PATCH', '/purchase-orders/%d/cancel' % po,
                                                    {'reason': 'S4 동시 취소'}, env.hq))
        total.update(tally(fire(calls)))
        inbounds = items_of(env.api.get('/inbounds?supplierOrderId=%d' % so, env.manager))
        live = [i for i in inbounds if i['status'] != 'CANCELED']
        order_status = env.api.get('/purchase-orders/%d' % po, env.hq)['status']
        if order_status == 'CANCELED' and live:
            violations += 1
    return {'tally': dict(sorted(total.items())), 'ok': violations == 0,
            'detail': '%d라운드 중 취소된 발주에 입고가 남은 라운드 %d' % (rounds, violations)}


def multi_line_order(env, skus, qty):
    """SKU마다 qty씩 요청하는 발주 한 건을 만든다."""
    return env.api.post('/orders', {
        'storeId': env.gangnam, 'requestedDeliveryAt': DELIVERY_AT, 'note': 'S4',
        'lines': [{'skuId': sku, 'requestedQuantity': qty} for sku in skus]}, env.owner)['storeOrderId']


def s_4_6(env):
    """두 SKU(각 2개 로트)를 서로 다른 순서로 요청하는 발주 20건을 동시에 할당해 여러 로트를 한 번에 잠그는 요청이 교차하게 한다."""
    a, b = env.next_sku(), env.next_sku()
    for sku in (a, b):
        env.stock(sku, 100)
        env.stock(sku, 100)
    orders = []
    for i in range(20):
        oid = multi_line_order(env, [a, b] if i % 2 == 0 else [b, a], 5)
        env.approve_assign(oid)
        orders.append(oid)
    results = fire([lambda o=o: env.client.request('POST', '/allocations', {'storeOrderId': o}, env.manager)
                    for o in orders])
    ta, tb = env.sku_total(a), env.sku_total(b)
    success = sum(1 for s, _ in results if 0 < s < 300)
    return {'tally': tally(results), 'ok': success == 20 and ta['allocatedQuantity'] == 100
            and tb['allocatedQuantity'] == 100,
            'detail': '성공 %d건, 할당 A %d / B %d (기대 100 / 100)'
                      % (success, ta['allocatedQuantity'], tb['allocatedQuantity'])}


def s_4_10(env):
    """검수 중 입고의 완료(새 재고 행 생성)와 같은 로트의 상태 변경(격리)을 동시에 호출 (--rounds 라운드)."""
    rounds = env.args.rounds
    sku = env.next_sku()
    total = Counter()
    bad = 0
    for _ in range(rounds):
        po = base.request_order(env.api, env.ctx, 'manager01', SEOUL, [(sku, 10)], 'S4 입고 완료 vs 로트 격리')
        so = base.confirm_order(env.api, env.ctx, po)[0]['supplierOrderId']
        inbound = base.receive(env.api, env.ctx, 'manager01', SEOUL, so, complete=False)
        lot_id = env.api.get('/inbounds/%d/details' % inbound, env.manager)['items'][0]['lotId']
        results = fire([
            lambda: env.client.request('PATCH', '/inbounds/%d/complete' % inbound, None, env.manager),
            lambda: env.client.request('PATCH', '/lots/%d/status' % lot_id,
                                       {'status': 'QUARANTINED', 'reason': 'S4 동시 격리'}, env.hq)])
        total.update(tally(results))
        bad += sum(1 for s, _ in results if s == 0 or s >= 500)
    return {'tally': dict(sorted(total.items())), 'ok': bad == 0,
            'detail': '%d라운드, 5xx·연결 오류 %d건' % (rounds, bad)}


def s_4_11(env):
    """할당·출고 생성까지 끝난 발주의 본사 취소와 같은 출고의 피킹 시작을 동시에 호출 (--rounds 라운드)."""
    rounds = env.args.rounds
    sku = env.next_sku()
    env.stock(sku, 1000)
    orders = []
    for _ in range(rounds):
        oid = env.store_order(sku, 1)
        env.approve_assign(oid)
        env.api.post('/allocations', {'storeOrderId': oid}, env.manager)
        ob = env.api.post('/outbounds', {'storeOrderId': oid, 'note': 'S4'}, env.manager)['outboundId']
        orders.append((oid, ob))
    total = Counter()
    for oid, ob in orders:
        results = fire([
            lambda: env.client.request('PATCH', '/orders/%d/cancel' % oid, {'reason': 'S4 취소'}, env.hq),
            lambda: env.client.request('PATCH', '/outbounds/%d/picking/start' % ob, None, env.manager)])
        total.update(tally(results))
    canceled = sum(1 for oid, _ in orders if env.order_status(oid) == 'CANCELED')
    live = rounds - canceled
    stock = env.sku_total(sku)
    unexpected = {k: v for k, v in total.items() if k[0] in '05'}
    return {'tally': dict(sorted(total.items())), 'ok': stock['allocatedQuantity'] == live and not unexpected,
            'detail': '취소 %d건, 살아 있는 발주 %d건, 재고 할당 %d (기대 %d), 5xx·연결 오류 %s'
                      % (canceled, live, stock['allocatedQuantity'], live, unexpected or '없음')}


def s_4_12(env):
    """같은 출고의 배송 시작(ship) 10건, 이어서 배송 완료(deliver) 10건을 각각 동시에 호출."""
    sku = env.next_sku()
    env.stock(sku, 100)
    ((ob, lines),) = prepare_outbounds(env, sku, 1)
    env.api.patch('/outbounds/%d/picking/complete' % ob, {'lines': lines}, env.manager)
    ship = fire([lambda: env.client.request('PATCH', '/outbounds/%d/ship' % ob, None, env.manager)
                 for _ in range(10)])
    deliver = fire([lambda: env.client.request('PATCH', '/outbounds/%d/deliver' % ob, None, env.manager)
                    for _ in range(10)])
    ship_ok = sum(1 for s, _ in ship if 0 < s < 300)
    deliver_ok = sum(1 for s, _ in deliver if 0 < s < 300)
    return {'tally': {'ship': tally(ship), 'deliver': tally(deliver)}, 'ok': ship_ok == 1 and deliver_ok == 1,
            'detail': 'ship 성공 %d건, deliver 성공 %d건 (기대 1, 1)' % (ship_ok, deliver_ok)}

def s_4_13(env):
    """업무 번호 채번: 서로 다른 발주의 입고 등록, 창고 발주 등록·확정, 지점 발주 등록, 출고 생성을 각각 20건 동시에 호출.
    번호를 '당일 개수 + 1'로 만들던 때는 같은 번호를 읽은 요청이 409 DUPLICATE_*_NO로 실패했다(#370)."""
    n = 20
    sku = env.next_sku()
    env.stock(sku, 1000)

    supplier_orders = [base.confirm_order(env.api, env.ctx, base.request_order(
        env.api, env.ctx, 'manager01', SEOUL, [(sku, 10)], 'S4 채번'))[0]['supplierOrderId'] for _ in range(n)]
    inbound = fire([lambda so=so: env.client.request('POST', '/inbounds', {
        'supplierOrderId': so, 'arrivedAt': '2026-11-16T09:00:00', 'note': 'S4'}, env.manager)
        for so in supplier_orders])

    purchase = fire([lambda: env.client.request('POST', '/purchase-orders', {
        'warehouseId': env.warehouse_id, 'note': 'S4 채번', 'lines': [{'skuId': sku, 'expectedQuantity': 1}]},
        env.manager) for _ in range(n)])

    store = fire([lambda: env.client.request('POST', '/orders', {
        'storeId': env.gangnam, 'requestedDeliveryAt': DELIVERY_AT, 'note': 'S4',
        'lines': [{'skuId': sku, 'requestedQuantity': 1}]}, env.owner) for _ in range(n)])

    orders = []
    for _ in range(n):
        oid = env.store_order(sku, 1)
        env.approve_assign(oid)
        env.api.post('/allocations', {'storeOrderId': oid}, env.manager)
        orders.append(oid)
    outbound = fire([lambda o=o: env.client.request('POST', '/outbounds', {'storeOrderId': o, 'note': 'S4'},
                                                    env.manager) for o in orders])

    # 공급처 발주서 번호는 발주 확정 때 만든다. 라인·공급처는 미리 읽어 두고 확정 요청만 동시에 보낸다.
    confirms = []
    sku_by_id = {s['skuId']: s for s in env.ctx['skus']}
    for _ in range(n):
        po = base.request_order(env.api, env.ctx, 'manager01', SEOUL, [(sku, 1)], 'S4 채번')
        items = env.api.get('/purchase-orders/%d/details' % po, env.hq)['items']
        confirms.append((po, [{'purchaseOrderLineId': it['purchaseOrderLineId'],
                               'supplierId': env.ctx['supplier'][base.BRAND_SUPPLIER[sku_by_id[it['skuId']]['brand']]]}
                              for it in items]))
    confirm = fire([lambda po=po, lines=lines: env.client.request(
        'PATCH', '/purchase-orders/%d/confirm' % po, {'lines': lines}, env.hq) for po, lines in confirms])

    parts = {'입고': inbound, '창고 발주': purchase, '공급처 발주서(확정)': confirm, '지점 발주': store, '출고': outbound}
    failed = {name: tally(r) for name, r in parts.items() if any(not (0 < s < 300) for s, _ in r)}
    return {'tally': {name: tally(r) for name, r in parts.items()}, 'ok': not failed,
            'detail': '실패한 요청이 있는 종류: %s' % (failed or '없음')}


def partial_close_rounds(env, rounds, extra_calls):
    """할당만 끝난 발주(출고 없음)마다 부분 종결 3건과 extra_calls가 만든 요청을 동시에 호출하고, 끝난 뒤 상태를 모은다."""
    sku = env.next_sku()
    env.stock(sku, 1000)
    before = env.sku_total(sku)['allocatedQuantity']
    orders = []
    for _ in range(rounds):
        oid = env.store_order(sku, 1)
        env.approve_assign(oid)
        env.api.post('/allocations', {'storeOrderId': oid}, env.manager)
        orders.append(oid)
    total = Counter()
    for oid in orders:
        calls = [lambda oid=oid: env.client.request('PATCH', '/orders/%d/complete-partial' % oid,
                                                    {'reason': 'S4 부분 종결'}, env.manager) for _ in range(3)]
        calls += extra_calls(oid)
        total.update(tally(fire(calls)))
    final = Counter()
    live_outbound = 0
    wrong = 0
    for oid in orders:
        detail = env.api.get('/orders/%d/details' % oid, env.hq)
        status = detail['status']
        live = [o for o in detail['outbounds'] if o['status'] != 'CANCELED']
        final[status] += 1
        live_outbound += len(live)
        # 종결·취소된 발주에 취소되지 않은 출고가 남으면 해제된 재고에 출고가 묶인 것이다.
        if status in ('COMPLETED', 'CANCELED') and live:
            wrong += 1
    stock = env.sku_total(sku)
    unexpected = {k: v for k, v in total.items() if k[0] in '05'}
    # 이 시나리오의 할당 1건은 취소되지 않은 출고에 묶여 있을 때만 남아야 한다.
    expected = before + live_outbound
    ok = stock['allocatedQuantity'] == expected and wrong == 0 and not unexpected
    return {'tally': dict(sorted(total.items())), 'ok': ok,
            'detail': '최종 상태 %s, 취소되지 않은 출고 %d건, 재고 할당 %d (기대 %d), 종결·취소 발주에 남은 출고 %d, 5xx·연결 오류 %s'
                      % (dict(final), live_outbound, stock['allocatedQuantity'], expected, wrong,
                         unexpected or '없음')}


def s_4_14(env):
    """남은 할당을 해제하는 부분 종결과 같은 발주의 출고 생성을 동시에 호출 (--rounds 라운드)."""
    return partial_close_rounds(env, env.args.rounds, lambda oid: [
        (lambda oid=oid: env.client.request('POST', '/outbounds', {'storeOrderId': oid, 'note': 'S4'}, env.manager))
        for _ in range(2)])


def s_4_15(env):
    """부분 종결과 같은 발주의 본사 취소를 동시에 호출 (--rounds 라운드)."""
    return partial_close_rounds(env, env.args.rounds, lambda oid: [
        (lambda oid=oid: env.client.request('PATCH', '/orders/%d/cancel' % oid, {'reason': 'S4 취소'}, env.hq))])


def s_4_16(env):
    """서로 다른 SKU를 동시에 할당해 모두 안전 재고 미만이 된다. 재고 부족 행을 넣을 때 갭 잠금 데드락이 나는지 본다(#450)."""
    skus = sorted({env.next_sku() for _ in range(10)})
    rounds = 5
    for sku in skus:
        env.stock(sku, rounds)
    results = []
    for _ in range(rounds):
        orders = []
        for sku in skus:
            # 안전 재고를 지금 가용 수량과 같게 두면 1개만 할당해도 새로 부족해진다.
            env.api.patch('/products/skus/%d' % sku, {'safetyStockQuantity': env.sku_total(sku)['availableQuantity']}, env.hq)
            oid = env.store_order(sku, 1)
            env.approve_assign(oid)
            orders.append(oid)
        results += fire([lambda o=o: env.client.request('POST', '/allocations', {'storeOrderId': o}, env.manager)
                         for o in orders])
    success = sum(1 for s, _ in results if 0 < s < 300)
    return {'tally': tally(results), 'ok': success == len(results),
            'detail': 'SKU %d개 × %d라운드, 성공 %d / %d' % (len(skus), rounds, success, len(results))}


SCENARIOS = [
    ('4-1', '서로 다른 발주 20건 동시 할당(가용 100, 수량 10씩)', s_4_1),
    ('4-2', '같은 발주 할당 20건', s_4_2),
    ('4-3', '같은 입고 완료 20건', s_4_3),
    ('4-4', '같은 재고 조정 20건', s_4_4),
    ('4-5', '같은 발주 승인·반려·취소 각 5건', s_4_5),
    ('4-6', '여러 로트를 서로 다른 순서로 잠그는 할당 교차', s_4_6),
    ('4-7', '같은 재고 피킹 완료 20건', s_4_7),
    ('4-8', '피킹 완료 vs 재고 조정 교차', s_4_8),
    ('4-9', '입고 등록 vs 발주 취소', s_4_9),
    ('4-10', '입고 완료(새 재고 행) vs 로트 격리', s_4_10),
    ('4-11', '발주 취소 vs 출고 피킹 시작', s_4_11),
    ('4-12', '같은 출고의 배송 시작·완료 중복 호출', s_4_12),
    ('4-13', '업무 번호 채번(입고·창고 발주·지점 발주·출고 동시 등록)', s_4_13),
    ('4-14', '발주 부분 종결 vs 출고 생성', s_4_14),
    ('4-15', '발주 부분 종결 vs 발주 취소', s_4_15),
    ('4-16', '서로 다른 SKU 동시 할당으로 새로 부족해짐', s_4_16),
]


def main():
    parser = argparse.ArgumentParser(description='S4 동시성 정합성 실행')
    parser.add_argument('--base-url', default='http://localhost:8081')
    parser.add_argument('--admin-id', default=base.read_env('WMS_ADMIN_LOGIN_ID') or 'admin')
    parser.add_argument('--admin-password', default=base.read_env('WMS_ADMIN_PASSWORD'))
    parser.add_argument('--db-container', default='wms-db', help='데드락 건수를 읽을 MySQL 컨테이너(빈 값이면 생략)')
    parser.add_argument('--only', default='', help='실행할 시나리오 번호(쉼표 구분). 예: 4-7,4-9')
    parser.add_argument('--rounds', type=int, default=20, help='4-8, 4-9, 4-14, 4-15의 반복 라운드 수')
    parser.add_argument('--repeat', type=int, default=1, help='시나리오 전체 반복 횟수')
    parser.add_argument('--lot-start', type=int, default=int(time.time()) % 100000 * 1000,
                        help='로트 번호 시작값(같은 DB에서 다시 실행해도 겹치지 않게 시각에서 만든다)')
    parser.add_argument('--label', default='run')
    parser.add_argument('--out', help='결과를 JSON으로 저장할 경로')
    args = parser.parse_args()
    if not args.admin_password:
        sys.exit('본사 관리자 비밀번호가 필요합니다(.env의 WMS_ADMIN_PASSWORD 또는 --admin-password).')

    only = {s.strip() for s in args.only.split(',') if s.strip()}
    env = Env(args)
    report = []
    for run in range(args.repeat):
        for number, title, func in SCENARIOS:
            if only and number not in only:
                continue
            before = deadlocks(args)
            started = time.time()
            try:
                result = func(env)
            except Exception as e:  # noqa: BLE001
                result = {'tally': {}, 'ok': False, 'detail': '실행 오류: %s' % e}
            after = deadlocks(args)
            result.update({'scenario': number, 'title': title, 'run': run + 1,
                           'seconds': round(time.time() - started, 1),
                           'deadlocks': None if before is None or after is None else after - before})
            if result['deadlocks']:
                result['ok'] = False
                result['detail'] += ' / 데드락 %d건' % result['deadlocks']
            report.append(result)
            log('[%s] %s  %s  (데드락 %s, %.1fs)\n     응답 %s\n     %s'
                % (number, title, '통과' if result['ok'] else '실패', result['deadlocks'], result['seconds'],
                   result['tally'], result['detail']))
    if args.out:
        with open(args.out, 'w', encoding='utf-8') as f:
            json.dump({'label': args.label, 'base_url': args.base_url, 'report': report}, f,
                      ensure_ascii=False, indent=2)
    failed = [r['scenario'] for r in report if not r['ok']]
    log('\n요약[%s]: %d건 중 실패 %d %s' % (args.label, len(report), len(failed), failed or ''))


if __name__ == '__main__':
    main()
