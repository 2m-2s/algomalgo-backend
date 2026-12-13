package com._2m2s.algomalgo.domain.auth.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com._2m2s.algomalgo.domain.auth.dto.GitHubLoginProfile;
import com._2m2s.algomalgo.domain.auth.dto.GitHubOAuthPurpose;
import com._2m2s.algomalgo.domain.auth.dto.LoginAccount;
import com._2m2s.algomalgo.domain.auth.exception.AuthErrorCode;
import com._2m2s.algomalgo.global.error.BusinessException;
import com._2m2s.algomalgo.global.error.GlobalErrorCode;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

@ExtendWith(MockitoExtension.class)
class GitHubOAuthLoginServiceTest {

	private static final String GITHUB_USER_URI = "https://api.github.com/user";
	private static final String TOKEN = "fixture-token";
	private static final String PUBLIC_PROFILE = """
			{
				"id": 42,
				"login": "sample",
				"avatar_url": "https://example.test/avatar.png",
				"email": "sample@example.test",
				"site_admin": false
			}
			""";

	@Mock
	private GitHubOAuthCallbackService callbacks;

	@Mock
	private GitHubLoginAccountService accounts;

	private GitHubOAuthLoginService service;
	private MockRestServiceServer server;
	private MockHttpServletRequest request;

	@BeforeEach
	void setUp() {
		var builder = RestClient.builder();
		server = MockRestServiceServer.bindTo(builder).build();
		service = new GitHubOAuthLoginService(callbacks, accounts, builder.build());
		request = new MockHttpServletRequest();
	}

	// FUNC-AUTH-002: 공개 프로필 조회 뒤 최신 시도를 확인하고 GitHub ID로 계정을 처리함.
	@Test
	void resolvesAccountFromPublicGithubProfile() {
		var exchange = exchange(GitHubOAuthPurpose.LOGIN);
		var profile = new GitHubLoginProfile(42L, "sample", "https://example.test/avatar.png", "sample@example.test");
		var account = new LoginAccount(7L, 2L);
		server.expect(requestTo(GITHUB_USER_URI))
				.andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN))
				.andRespond(withSuccess(PUBLIC_PROFILE, MediaType.APPLICATION_JSON).header("X-OAuth-Scopes", ""));
		when(accounts.resolve(profile)).thenReturn(account);

		assertEquals(account, service.resolveAccount(request, exchange));

		var order = inOrder(callbacks, accounts);
		order.verify(callbacks).requireLatest(request, exchange);
		order.verify(accounts).resolve(profile);
		server.verify();
	}

	// FUNC-AUTH-002: 로그인용 토큰에 추가 scope가 있으면 프로필을 조회하지 않음.
	@Test
	void rejectsAdditionalTokenScopesBeforeCallingGithub() {
		var exchange = exchange(GitHubOAuthPurpose.LOGIN, "user:email");

		var failure = assertThrows(BusinessException.class, () -> service.resolveAccount(request, exchange));

		assertEquals(AuthErrorCode.GITHUB_AUTH_FAILED, failure.getErrorCode());
		verifyNoInteractions(callbacks, accounts);
		server.verify();
	}

	// FUNC-AUTH-002: GitHub가 응답 헤더로 추가 scope를 알리면 계정을 처리하지 않음.
	@Test
	void rejectsAdditionalScopesReportedByGithub() {
		var exchange = exchange(GitHubOAuthPurpose.LOGIN);
		server.expect(requestTo(GITHUB_USER_URI))
				.andRespond(withSuccess(PUBLIC_PROFILE, MediaType.APPLICATION_JSON).header("X-OAuth-Scopes", "repo"));

		var failure = assertThrows(BusinessException.class, () -> service.resolveAccount(request, exchange));

		assertEquals(AuthErrorCode.GITHUB_AUTH_FAILED, failure.getErrorCode());
		verifyNoInteractions(callbacks, accounts);
		server.verify();
	}

	// FUNC-AUTH-002: 프로필 조회 중 시도나 세션이 바뀌면 계정 처리로 넘기지 않음.
	@Test
	void rejectsStaleCallbackAfterProfileLookup() {
		var exchange = exchange(GitHubOAuthPurpose.LOGIN);
		server.expect(requestTo(GITHUB_USER_URI)).andRespond(withSuccess(PUBLIC_PROFILE, MediaType.APPLICATION_JSON));
		doThrow(new BusinessException(AuthErrorCode.INVALID_OAUTH_STATE))
				.when(callbacks).requireLatest(request, exchange);

		var failure = assertThrows(BusinessException.class, () -> service.resolveAccount(request, exchange));

		assertEquals(AuthErrorCode.INVALID_OAUTH_STATE, failure.getErrorCode());
		verifyNoInteractions(accounts);
		server.verify();
	}

	// FUNC-AUTH-002: 일반 로그인 목적만 계정 처리로 연결함.
	@Test
	void rejectsOtherPurposes() {
		var exchange = exchange(GitHubOAuthPurpose.WITHDRAWAL_CANCEL);

		var failure = assertThrows(BusinessException.class, () -> service.resolveAccount(request, exchange));

		assertEquals(GlobalErrorCode.INVALID_INPUT, failure.getErrorCode());
		verifyNoInteractions(callbacks, accounts);
		server.verify();
	}

	// FUNC-AUTH-002: 제공자의 오류 본문을 노출하지 않고 조회 실패 코드로 변환함.
	@Test
	void handlesGithubProfileFailure() {
		var exchange = exchange(GitHubOAuthPurpose.LOGIN);
		server.expect(requestTo(GITHUB_USER_URI))
				.andRespond(withStatus(HttpStatus.BAD_GATEWAY).body("fixture-provider-error"));

		var failure = assertThrows(BusinessException.class, () -> service.resolveAccount(request, exchange));

		assertEquals(AuthErrorCode.GITHUB_AUTH_FAILED, failure.getErrorCode());
		assertEquals("GITHUB_AUTH_FAILED", failure.getMessage());
		verifyNoInteractions(callbacks, accounts);
		server.verify();
	}

	// FUNC-AUTH-002, FUNC-AUTH-003: 정수가 아닌 ID를 변환하지 않고 필수 정보 누락으로 처리함.
	@Test
	void doesNotCoerceNonIntegerGithubId() {
		var exchange = exchange(GitHubOAuthPurpose.LOGIN);
		var profile = new GitHubLoginProfile(null, "sample", "https://example.test/avatar.png", "sample@example.test");
		server.expect(requestTo(GITHUB_USER_URI))
				.andRespond(withSuccess(PUBLIC_PROFILE.replace("42", "42.9"), MediaType.APPLICATION_JSON));
		when(accounts.resolve(profile)).thenThrow(new BusinessException(AuthErrorCode.GITHUB_PROFILE_INCOMPLETE));

		var failure = assertThrows(BusinessException.class, () -> service.resolveAccount(request, exchange));

		assertEquals(AuthErrorCode.GITHUB_PROFILE_INCOMPLETE, failure.getErrorCode());
		server.verify();
	}

	private GitHubOAuthCallbackService.VerifiedExchange exchange(GitHubOAuthPurpose purpose, String... scopes) {
		var registration = CommonOAuth2Provider.GITHUB.getBuilder("github")
				.clientId("fixture-client")
				.clientSecret("fixture-credential")
				.build();
		var authorization = OAuth2AuthorizationRequest.authorizationCode()
				.authorizationUri(registration.getProviderDetails().getAuthorizationUri())
				.clientId(registration.getClientId())
				.state("fixture-state")
				.build();
		var tokens = OAuth2AccessTokenResponse.withToken(TOKEN)
				.tokenType(OAuth2AccessToken.TokenType.BEARER)
				.scopes(Set.of(scopes))
				.build();

		return new GitHubOAuthCallbackService.VerifiedExchange(
				purpose, request.getSession().getId(), registration, authorization, tokens);
	}
}
