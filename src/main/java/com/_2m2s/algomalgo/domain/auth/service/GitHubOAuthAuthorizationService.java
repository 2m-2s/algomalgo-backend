package com._2m2s.algomalgo.domain.auth.service;

import com._2m2s.algomalgo.domain.auth.dto.GitHubOAuthPurpose;
import com._2m2s.algomalgo.global.error.BusinessException;
import com._2m2s.algomalgo.global.error.GlobalErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.util.Optional;
import java.util.Set;
import org.springframework.dao.DataAccessException;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.stereotype.Service;

/** FUNC-AUTH-001 GitHub 인증 목적에 맞는 인가 요청을 생성하고 브라우저 세션에 저장함. */
@Service
public class GitHubOAuthAuthorizationService {

	static final String PURPOSE_ATTRIBUTE = "purpose";
	static final String SERVICE_USER_ID_ATTRIBUTE = "service_user_id";

	static final String GITHUB_REGISTRATION_ID = "github";
	private static final String AUTHORIZATION_BASE_URI = "/oauth2/authorization";

	private final AuthorizationRequestRepository<OAuth2AuthorizationRequest> authorizationRequests;
	private final DefaultOAuth2AuthorizationRequestResolver publicProfileResolver;
	private final DefaultOAuth2AuthorizationRequestResolver publicRepositoryResolver;

	public GitHubOAuthAuthorizationService(ClientRegistrationRepository registrations,
			AuthorizationRequestRepository<OAuth2AuthorizationRequest> authorizationRequests) {
		this.authorizationRequests = authorizationRequests;
		this.publicProfileResolver = createResolver(registrations, Set.of());
		this.publicRepositoryResolver = createResolver(registrations, Set.of("public_repo"));
	}

	// FUNC-AUTH-001: 검증된 사용자 ID로 요청 목적을 확인하고, 홈으로 갈 때는 빈 값을 반환함.
	public Optional<URI> prepareRedirect(HttpServletRequest request, HttpServletResponse response,
			Long authenticatedUserId) {
		return prepareRedirect(request, response, authenticatedUserId, resolvePurpose(request));
	}

	// FUNC-AUTH-001: 검증한 목적에 맞는 인가 요청을 만들어 브라우저 세션과 함께 저장함.
	Optional<URI> prepareRedirect(HttpServletRequest request, HttpServletResponse response,
			Long authenticatedUserId, GitHubOAuthPurpose purpose) {
		boolean repositoryConnect = purpose == GitHubOAuthPurpose.REPOSITORY_CONNECT;
		boolean authenticated = authenticatedUserId != null && request.getSession(false) != null;

		if (repositoryConnect && !authenticated) {
			throw new BusinessException(GlobalErrorCode.UNAUTHORIZED);
		}
		if (!repositoryConnect && authenticated) {
			return Optional.empty();
		}

		var resolver = repositoryConnect ? publicRepositoryResolver : publicProfileResolver;
		var resolvedRequest = resolver.resolve(request, GITHUB_REGISTRATION_ID);
		var authorizationRequest = OAuth2AuthorizationRequest.from(resolvedRequest)
				.authorizationRequestUri(resolvedRequest.getAuthorizationRequestUri())
				.attributes(attributes -> {
					attributes.put(PURPOSE_ATTRIBUTE, purpose.name());
					if (repositoryConnect) {
						attributes.put(SERVICE_USER_ID_ATTRIBUTE, authenticatedUserId);
					}
				})
				.build();

		try {
			authorizationRequests.saveAuthorizationRequest(authorizationRequest, request, response);
		} catch (DataAccessException e) {
			throw new BusinessException(GlobalErrorCode.SERVICE_UNAVAILABLE);
		}
		return Optional.of(URI.create(authorizationRequest.getAuthorizationRequestUri()));
	}

	// FUNC-AUTH-001: 목적이 생략되면 LOGIN으로 처리하고 중복되거나 알 수 없는 목적은 거절함.
	static GitHubOAuthPurpose resolvePurpose(HttpServletRequest request) {
		String[] values = request.getParameterValues("purpose");
		if (values == null) {
			return GitHubOAuthPurpose.LOGIN;
		}
		if (values.length != 1) {
			throw new BusinessException(GlobalErrorCode.INVALID_INPUT);
		}
		try {
			return GitHubOAuthPurpose.valueOf(values[0]);
		} catch (IllegalArgumentException e) {
			throw new BusinessException(GlobalErrorCode.INVALID_INPUT);
		}
	}

	// FUNC-AUTH-001: PKCE를 적용하고 공개 프로필 요청에는 빈 scope를 명시함.
	private static DefaultOAuth2AuthorizationRequestResolver createResolver(ClientRegistrationRepository registrations,
			Set<String> scopes) {
		var resolver = new DefaultOAuth2AuthorizationRequestResolver(registrations, AUTHORIZATION_BASE_URI);
		resolver.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce()
				.andThen(builder -> {
					builder.scopes(scopes);
					if (scopes.isEmpty()) {
						builder.authorizationRequestUri(uri -> uri
								.replaceQueryParam(OAuth2ParameterNames.SCOPE, "").build());
					}
				}));
		return resolver;
	}
}
