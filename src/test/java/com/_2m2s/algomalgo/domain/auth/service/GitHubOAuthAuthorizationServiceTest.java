package com._2m2s.algomalgo.domain.auth.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com._2m2s.algomalgo.global.error.BusinessException;
import com._2m2s.algomalgo.global.error.GlobalErrorCode;
import java.net.URI;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.core.endpoint.PkceParameterNames;
import org.springframework.web.util.UriComponentsBuilder;

@ExtendWith(MockitoExtension.class)
class GitHubOAuthAuthorizationServiceTest {

	@Mock
	private AuthorizationRequestRepository<OAuth2AuthorizationRequest> authorizationRequests;

	@Captor
	private ArgumentCaptor<OAuth2AuthorizationRequest> savedRequest;

	private GitHubOAuthAuthorizationService service;
	private MockHttpServletRequest request;
	private MockHttpServletResponse response;

	@BeforeEach
	void setUp() {
		var registration = CommonOAuth2Provider.GITHUB.getBuilder("github")
				.clientId("fixture-client")
				.clientSecret("fixture-secret")
				.build();
		var registrations = new InMemoryClientRegistrationRepository(registration);
		service = new GitHubOAuthAuthorizationService(registrations, authorizationRequests);
		request = new MockHttpServletRequest("GET", "/oauth2/authorization/github");
		response = new MockHttpServletResponse();
	}

	// FUNC-AUTH-001: 기본 로그인은 빈 scope와 PKCE로 요청하고 목적과 검증값을 저장함.
	@Test
	void loginRequestsPublicProfileOnly() {
		URI redirect = service.prepareRedirect(request, response, null).orElseThrow();

		var query = UriComponentsBuilder.fromUri(redirect).build(true).getQueryParams();
		assertTrue(redirect.getRawQuery().matches("(^|.*&)scope=(&.*|$)"));
		assertEquals("S256", query.getFirst(PkceParameterNames.CODE_CHALLENGE_METHOD));

		verify(authorizationRequests).saveAuthorizationRequest(
				savedRequest.capture(), same(request),
				same(response));
		var attributes = savedRequest.getValue().getAttributes();
		assertEquals("LOGIN", attributes.get(GitHubOAuthAuthorizationService.PURPOSE_ATTRIBUTE));
		assertTrue(attributes.get(PkceParameterNames.CODE_VERIFIER) instanceof String);
	}

	// FUNC-AUTH-001: 로그인된 사용자의 저장소 동의 요청은 public_repo 범위와 사용자 ID를 사용함.
	@Test
	void repositoryConsentUsesPublicRepoAndBindsUser() {
		request.setParameter("purpose", "REPOSITORY_CONNECT");
		request.getSession();

		URI redirect = service.prepareRedirect(request, response, 7L).orElseThrow();

		var query = UriComponentsBuilder.fromUri(redirect).build(true).getQueryParams();
		assertEquals("public_repo", query.getFirst(OAuth2ParameterNames.SCOPE));
		verify(authorizationRequests).saveAuthorizationRequest(
				savedRequest.capture(), same(request),
				same(response));
		assertEquals(7L, savedRequest.getValue().getAttributes()
				.get(GitHubOAuthAuthorizationService.SERVICE_USER_ID_ATTRIBUTE));
	}

	// FUNC-AUTH-001: 서비스 로그인 세션이 없으면 저장소 동의 요청을 거절함.
	@Test
	void repositoryConsentRequiresServiceSession() {
		request.setParameter("purpose", "REPOSITORY_CONNECT");

		var error = assertThrows(BusinessException.class, () -> service.prepareRedirect(request, response, null));

		assertEquals(GlobalErrorCode.UNAUTHORIZED, error.getErrorCode());
		verifyNoInteractions(authorizationRequests);
	}

	// FUNC-AUTH-001: 로그인된 사용자는 탈퇴 재인증을 시작하지 않고 홈으로 안내함.
	@Test
	void withdrawalReauthenticationForLoggedInBrowserUsesHome() {
		request.setParameter("purpose", "WITHDRAWAL_CANCEL");
		request.getSession();

		assertTrue(service.prepareRedirect(request, response, 7L).isEmpty());
		verifyNoInteractions(authorizationRequests);
	}

	// FUNC-AUTH-001: 유효하지 않은 목적을 받으면 인증을 시작하지 않음.
	@Test
	void invalidPurposeIsRejected() {
		request.setParameter("purpose", "UNKNOWN");

		var error = assertThrows(BusinessException.class, () -> service.prepareRedirect(request, response, null));

		assertEquals(GlobalErrorCode.INVALID_INPUT, error.getErrorCode());
		verifyNoInteractions(authorizationRequests);
	}
}
