package com._2m2s.algomalgo.domain.auth.service;

import com._2m2s.algomalgo.domain.auth.dto.GitHubOAuthPurpose;
import com._2m2s.algomalgo.domain.auth.exception.AuthErrorCode;
import com._2m2s.algomalgo.global.error.BusinessException;
import com._2m2s.algomalgo.global.error.ErrorCode;
import com._2m2s.algomalgo.global.error.GlobalErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.util.UriComponentsBuilder;

/** FUNC-AUTH-001, FUNC-AUTH-002, FUNC-AUTH-006 GitHub 일반 로그인을 시작하고 콜백 결과를 처리함. */
@Service
public class GitHubOAuthHttpService {

	private final GitHubOAuthAuthorizationService authorization;
	private final GitHubOAuthCallbackService callbacks;
	private final GitHubOAuthLoginService logins;
	private final LoginSessionService sessions;
	private final URI landing;
	private final URI home;

	GitHubOAuthHttpService(GitHubOAuthAuthorizationService authorization, GitHubOAuthCallbackService callbacks,
			GitHubOAuthLoginService logins, LoginSessionService sessions,
			@Value("${app.frontend-url}") String frontendUrl) {
		this.authorization = authorization;
		this.callbacks = callbacks;
		this.logins = logins;
		this.sessions = sessions;
		this.landing = URI.create(frontendUrl);
		this.home = UriComponentsBuilder.fromUri(landing).pathSegment("home").build(true).toUri();
	}

	// FUNC-AUTH-001: 로그인 세션이 유효하면 홈으로 보내고 그 외에는 GitHub 인증을 시작함.
	public void handleAuthorizationStart(HttpServletRequest request, HttpServletResponse response) throws IOException {
		boolean startedWithoutSession = false;
		try {
			GitHubOAuthPurpose purpose = GitHubOAuthAuthorizationService.resolvePurpose(request);
			if (purpose != GitHubOAuthPurpose.LOGIN) {
				throw new BusinessException(GlobalErrorCode.INVALID_INPUT);
			}

			HttpSession browserSession = request.getSession(false);
			startedWithoutSession = browserSession == null;
			Long userId = sessions.currentUserId(browserSession);
			URI location = authorization.prepareRedirect(request, response, userId, purpose).orElse(home);
			redirect(response, location);
		} catch (BusinessException | DataAccessException | CannotCreateTransactionException e) {
			discardNewBrowserSession(request, startedWithoutSession);
			if (response.isCommitted()) {
				throw e;
			}
			ErrorCode error = e instanceof BusinessException failure
					? failure.getErrorCode() : GlobalErrorCode.SERVICE_UNAVAILABLE;
			redirect(response, failureLocation(error));
		} catch (IOException e) {
			discardNewBrowserSession(request, startedWithoutSession);
			throw e;
		}
	}

	// FUNC-AUTH-001: 실패한 OAuth 시작에서 새로 만든 브라우저 세션만 폐기함.
	private void discardNewBrowserSession(HttpServletRequest request, boolean startedWithoutSession) {
		if (startedWithoutSession) {
			sessions.discard(request.getSession(false));
		}
	}

	// FUNC-AUTH-002: 계정 처리와 Redis 세션 발급이 끝나면 홈으로 이동함.
	public void handleLoginCallback(HttpServletRequest request, HttpServletResponse response) throws IOException {
		HttpSession issuedSession = null;
		try {
			var exchange = callbacks.exchange(request, response);
			var account = logins.resolveAccount(request, exchange);
			callbacks.claimSessionIssuance(request, exchange);

			issuedSession = request.getSession(false);
			if (issuedSession == null) {
				throw new BusinessException(AuthErrorCode.INVALID_OAUTH_STATE);
			}
			sessions.issue(account, issuedSession, request, response);
			redirect(response, home);
		} catch (BusinessException e) {
			redirect(response, failureLocation(e.getErrorCode()));
		} catch (DataAccessException e) {
			sessions.discard(issuedSession);
			if (response.isCommitted()) {
				throw e;
			}
			redirect(response, failureLocation(GlobalErrorCode.SERVICE_UNAVAILABLE));
		} catch (IOException e) {
			sessions.discard(issuedSession);
			throw e;
		}
	}

	// FUNC-AUTH-001, FUNC-AUTH-002: 서버에서 정한 랜딩 주소에 서비스 오류 코드만 추가함.
	private URI failureLocation(ErrorCode error) {
		return UriComponentsBuilder.fromUri(landing).replaceQueryParam("errorCode", error.getCode())
				.build(true).toUri();
	}

	// FUNC-AUTH-001, FUNC-AUTH-002: Spring Session이 세션을 저장하는 응답 커밋과 함께 본문 없는 302를 보냄.
	private static void redirect(HttpServletResponse response, URI location) throws IOException {
		response.setStatus(HttpServletResponse.SC_FOUND);
		response.setHeader(HttpHeaders.LOCATION, location.toASCIIString());
		response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
		response.setHeader("Referrer-Policy", "no-referrer");
		response.setContentLength(0);
		response.flushBuffer();
	}
}
