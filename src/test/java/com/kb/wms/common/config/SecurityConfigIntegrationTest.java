package com.kb.wms.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.kb.wms.common.security.AuthenticatedUser;
import com.kb.wms.common.security.AuthenticatedUserResolver;
import com.kb.wms.common.security.JwtProvider;
import com.kb.wms.common.security.UserRole;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

/**
 * 인증 필터가 붙은 실제 필터 체인에서 토큰 없음·위조 토큰은 401, 가입·로그인·API 문서·헬스 체크만 열려 있는지 확인한다.
 * 도메인별 역할 규칙은 각 도메인의 *AuthorizationTest가 확인한다.
 */
@SpringBootTest
@TestPropertySource(properties = {
        "spring.flyway.enabled=false",
        // 다른 통합 테스트 컨텍스트와 인메모리 DB 스키마가 섞이지 않도록 전용 DB를 쓴다(Category.depth가 MySQL 전용 타입이라 MySQL 모드).
        "spring.datasource.url=jdbc:h2:mem:security_config;MODE=MySQL;DB_CLOSE_DELAY=-1"
})
@AutoConfigureMockMvc
class SecurityConfigIntegrationTest {

    // 본사 관리자가 조회할 수 있는 임의의 업무 API
    private static final String BRANDS = "/api/v1/products/brands";
    private static final String OPEN_ENDPOINT = "/api/v1/outbounds?createdFrom=2026-10-01T00:00:00&createdTo=2026-10-31T23:59:59";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JwtProvider jwtProvider;
    @MockitoBean
    private AuthenticatedUserResolver userResolver;
    @Value("${wms.jwt.secret}")
    private String jwtSecret;

    private static final long HQ_ID = 1L;
    private static final long MANAGER_ID = 2L;
    private static final long OWNER_ID = 3L;
    private static final long UNKNOWN_ID = 99L;

    @BeforeEach
    void stubUsers() {
        // 토큰은 사용자 ID만 담고, 역할·소속은 필터가 리졸버(DB)에서 읽는다. 없는 사용자(UNKNOWN_ID)는 비어 있다.
        when(userResolver.resolve(HQ_ID)).thenReturn(
                Optional.of(new AuthenticatedUser(HQ_ID, UserRole.HQ_ADMIN, List.of(), List.of())));
        when(userResolver.resolve(MANAGER_ID)).thenReturn(
                Optional.of(new AuthenticatedUser(MANAGER_ID, UserRole.WAREHOUSE_MANAGER, List.of(1L), List.of())));
        when(userResolver.resolve(OWNER_ID)).thenReturn(
                Optional.of(new AuthenticatedUser(OWNER_ID, UserRole.STORE_OWNER, List.of(), List.of(1L))));
        when(userResolver.resolve(UNKNOWN_ID)).thenReturn(Optional.empty());
    }

    @Test
    @DisplayName("토큰이 없으면 업무 API는 401이다")
    void withoutToken() throws Exception {
        mockMvc.perform(get(OPEN_ENDPOINT)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(BRANDS)).andExpect(status().isUnauthorized());
        // 어느 규칙에도 해당하지 않는 경로도 로그인이 필요하다
        mockMvc.perform(get("/api/v1/unknown")).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("유효하지 않은 토큰이면 401이다")
    void withInvalidToken() throws Exception {
        mockMvc.perform(get(OPEN_ENDPOINT).header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("유효한 토큰이면 업무 API를 호출할 수 있다")
    void withValidToken() throws Exception {
        String token = jwtProvider.createAccessToken(HQ_ID);

        mockMvc.perform(get(OPEN_ENDPOINT).header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        mockMvc.perform(get(BRANDS).header("Authorization", "Bearer " + token)).andExpect(status().isOk());
    }

    /** 서버와 같은(또는 다른) 키로 서명한 토큰을 만든다. 만료 시각을 과거로 주면 만료된 토큰이 된다. */
    private String tokenSigned(String secret, long expiresInMillis) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .subject(String.valueOf(HQ_ID))
                .issuedAt(new Date(now - 7_200_000L))
                .expiration(new Date(now + expiresInMillis))
                .signWith(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8)), Jwts.SIG.HS256)
                .compact();
    }

    @Test
    @DisplayName("만료된 토큰은 서명이 맞아도 401 UNAUTHORIZED이고, 같은 조건의 유효한 토큰은 통과한다")
    void expiredToken() throws Exception {
        String expired = tokenSigned(jwtSecret, -60_000L);
        String valid = tokenSigned(jwtSecret, 3_600_000L);

        mockMvc.perform(get(OPEN_ENDPOINT).header("Authorization", "Bearer " + expired))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
        mockMvc.perform(get(OPEN_ENDPOINT).header("Authorization", "Bearer " + valid))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("다른 키로 서명한 토큰은 클레임이 그럴듯해도 401이다")
    void tokenSignedWithOtherKey() throws Exception {
        String forged = tokenSigned("another-secret-key-0123456789-0123456789-xyz", 3_600_000L);

        mockMvc.perform(get(OPEN_ENDPOINT).header("Authorization", "Bearer " + forged))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("토큰에 역할 클레임을 넣어도 무시하고 DB 기준 역할로 인가한다")
    void roleComesFromDatabase_notFromToken() throws Exception {
        long now = System.currentTimeMillis();
        String claimsHqButOwner = Jwts.builder()
                .subject(String.valueOf(OWNER_ID))
                .claim("role", "HQ_ADMIN")
                .issuedAt(new Date(now))
                .expiration(new Date(now + 3_600_000L))
                .signWith(Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8)), Jwts.SIG.HS256)
                .compact();

        mockMvc.perform(get("/api/v1/users").header("Authorization", "Bearer " + claimsHqButOwner))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("서명이 유효해도 사용자를 찾을 수 없거나 ACTIVE가 아니면(리졸버가 비어 있으면) 401이다")
    void unknownOrInactiveUser() throws Exception {
        String token = jwtProvider.createAccessToken(UNKNOWN_ID);

        mockMvc.perform(get(OPEN_ENDPOINT).header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("가입·로그인·API 문서·헬스 체크는 토큰 없이 호출할 수 있다 (본문 검증 오류 400은 보안을 통과했다는 뜻)")
    void openEndpoints() throws Exception {
        mockMvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/v3/api-docs")).andExpect(status().isOk());
    }

    private String bearer(UserRole role) {
        long userId = switch (role) {
            case HQ_ADMIN -> HQ_ID;
            case WAREHOUSE_MANAGER -> MANAGER_ID;
            case STORE_OWNER -> OWNER_ID;
        };
        return "Bearer " + jwtProvider.createAccessToken(userId);
    }

    @Test
    @DisplayName("/users는 토큰이 없으면 401, HQ_ADMIN이 아니면 403, HQ_ADMIN이면 통과한다")
    void usersRequireHqAdmin() throws Exception {
        mockMvc.perform(get("/api/v1/users")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/users").header("Authorization", bearer(UserRole.STORE_OWNER)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/users").header("Authorization", bearer(UserRole.HQ_ADMIN)))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("/auth/me는 토큰이 없으면 401이고, 유효한 토큰이면 토큰 주체로 조회한다")
    void meRequiresToken() throws Exception {
        mockMvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
        // 토큰의 사용자(ID 2)가 DB에 없으면 404 USER_NOT_FOUND: 필터가 만든 인증 주체가 컨트롤러까지 전달됐다는 뜻이다.
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", bearer(UserRole.WAREHOUSE_MANAGER)))
                .andExpect(status().isNotFound());
    }
}
