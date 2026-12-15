package com._2m2s.algomalgo.domain.auth.service;

import com._2m2s.algomalgo.domain.auth.dto.GitHubLoginProfile;
import com._2m2s.algomalgo.domain.auth.dto.GitHubOAuthPurpose;
import com._2m2s.algomalgo.domain.auth.dto.LoginAccount;
import com._2m2s.algomalgo.domain.auth.exception.AuthErrorCode;
import com._2m2s.algomalgo.global.error.BusinessException;
import com._2m2s.algomalgo.global.error.GlobalErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

/** FUNC-AUTH-002 공개 GitHub 프로필을 확인해 일반 로그인용 서비스 계정을 확정함. */
@Service
class GitHubOAuthLoginService {

	private static final MediaType GITHUB_JSON = MediaType.parseMediaType("application/vnd.github+json");
	private static final String GITHUB_OAUTH_SCOPES = "X-OAuth-Scopes";

	private final GitHubOAuthCallbackService callbacks;
	private final GitHubLoginAccountService accounts;
	private final RestClient restClient;

	GitHubOAuthLoginService(GitHubOAuthCallbackService callbacks, GitHubLoginAccountService accounts,
			@Qualifier("githubProfileRestClient") RestClient restClient) {
		this.callbacks = callbacks;
		this.accounts = accounts;
		this.restClient = restClient;
	}

	// FUNC-AUTH-002: 일반 로그인 프로필 조회 뒤에도 유효한 시도인지 확인하고 계정을 처리함.
	LoginAccount resolveAccount(HttpServletRequest request, GitHubOAuthCallbackService.VerifiedExchange exchange) {
		if (exchange.purpose() != GitHubOAuthPurpose.LOGIN) {
			throw new BusinessException(GlobalErrorCode.INVALID_INPUT);
		}

		GitHubLoginProfile profile = loadPublicProfile(exchange);
		callbacks.requireLatest(request, exchange);
		try {
			return accounts.resolve(profile);
		} catch (DataAccessException | CannotCreateTransactionException e) {
			throw new BusinessException(GlobalErrorCode.SERVICE_UNAVAILABLE);
		}
	}

	// FUNC-AUTH-002, FUNC-AUTH-003: 추가 권한이 없는 토큰으로만 GitHub 공개 프로필을 읽음.
	private GitHubLoginProfile loadPublicProfile(GitHubOAuthCallbackService.VerifiedExchange exchange) {
		var token = exchange.tokens().getAccessToken();
		if (!token.getScopes().isEmpty()) {
			throw new BusinessException(AuthErrorCode.GITHUB_AUTH_FAILED);
		}

		String userInfoUri = exchange.registration().getProviderDetails().getUserInfoEndpoint().getUri();
		ResponseEntity<JsonNode> response;
		try {
			response = restClient.get()
					.uri(userInfoUri)
					.headers(headers -> headers.setBearerAuth(token.getTokenValue()))
					.accept(GITHUB_JSON)
					.retrieve()
					.toEntity(JsonNode.class);
		} catch (RestClientException e) {
			throw new BusinessException(AuthErrorCode.GITHUB_AUTH_FAILED);
		}

		JsonNode profile = response.getBody();
		boolean hasAdditionalScopes = response.getHeaders().getValuesAsList(GITHUB_OAUTH_SCOPES)
				.stream().anyMatch(StringUtils::hasText);
		if (profile == null || !profile.isObject() || hasAdditionalScopes) {
			throw new BusinessException(AuthErrorCode.GITHUB_AUTH_FAILED);
		}

		JsonNode githubId = profile.path("id");
		Long id = githubId.isIntegralNumber() && githubId.canConvertToLong() ? githubId.longValue() : null;
		return new GitHubLoginProfile(id, readString(profile, "login"), readString(profile, "avatar_url"),
				readString(profile, "email"));
	}

	private static String readString(JsonNode profile, String name) {
		JsonNode value = profile.path(name);
		return value.isString() ? value.stringValue() : null;
	}
}
