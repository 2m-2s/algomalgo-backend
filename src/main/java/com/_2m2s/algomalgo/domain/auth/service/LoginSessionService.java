package com._2m2s.algomalgo.domain.auth.service;

import com._2m2s.algomalgo.domain.auth.dto.LoginAccount;
import com._2m2s.algomalgo.domain.auth.dto.LoginSessionPrincipal;
import com._2m2s.algomalgo.domain.auth.entity.AccountStatus;
import com._2m2s.algomalgo.domain.auth.repository.UserRepository;
import com._2m2s.algomalgo.global.error.BusinessException;
import com._2m2s.algomalgo.global.error.GlobalErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.stereotype.Service;

/** FUNC-AUTH-005, FUNC-AUTH-006 서비스 로그인 세션을 발급하고 보호 요청에서 유효성을 검증함. */
@Service("loginSessionAuthorization")
class LoginSessionService implements AuthorizationManager<RequestAuthorizationContext> {

	private static final Duration LOGIN_IDLE_TIMEOUT = Duration.ofHours(5);
	private static final String LAST_AUTHENTICATED_AT = LoginSessionService.class.getName() + ".lastAuthenticatedAt";

	private final UserRepository users;
	private final SecurityContextRepository contexts;
	private final CsrfTokenRepository csrfTokens;

	LoginSessionService(UserRepository users, SecurityContextRepository contexts, CsrfTokenRepository csrfTokens) {
		this.users = users;
		this.contexts = contexts;
		this.csrfTokens = csrfTokens;
	}

	// FUNC-AUTH-006: 로그인 직전 계정을 확인하고 브라우저 세션 ID를 교체한 뒤 인증 정보를 저장함.
	void issue(LoginAccount account, HttpSession session, HttpServletRequest request, HttpServletResponse response) {
		var user = users.findById(account.userId())
				.orElseThrow(() -> new BusinessException(GlobalErrorCode.UNAUTHORIZED));
		if (user.getStatus() != AccountStatus.ACTIVE) {
			throw new BusinessException(GlobalErrorCode.ACCOUNT_WITHDRAWN);
		}
		if (user.getSessionVersion() != account.sessionVersion()) {
			throw new BusinessException(GlobalErrorCode.UNAUTHORIZED);
		}

		request.changeSessionId();
		Instant now = Instant.now();
		session.setMaxInactiveInterval(Math.toIntExact(LOGIN_IDLE_TIMEOUT.toSeconds()));
		session.setAttribute(LAST_AUTHENTICATED_AT, now);

		var principal = new LoginSessionPrincipal(account.userId(), account.sessionVersion(), UUID.randomUUID(),
				now, request.getHeader(HttpHeaders.USER_AGENT));
		var authentication = UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of());
		var context = SecurityContextHolder.createEmptyContext();
		context.setAuthentication(authentication);
		contexts.saveContext(context, request, response);
		SecurityContextHolder.setContext(context);

		// FUNC-AUTH-002: 브라우저에 기존 CSRF 쿠키가 있으면 로그인 성공 시 새 토큰으로 교체함.
		if (csrfTokens.loadToken(request) != null) {
			csrfTokens.saveToken(csrfTokens.generateToken(request), request, response);
		}
	}

	// FUNC-AUTH-001: 유효한 로그인 세션의 사용자 ID를 마지막 인증 시각 갱신 없이 가져옴.
	Long currentUserId(HttpSession session) {
		if (session == null) {
			return null;
		}
		Authentication current = SecurityContextHolder.getContext().getAuthentication();
		var principal = resolveCurrentPrincipal(current, session, Instant.now());
		return principal == null ? null : principal.userId();
	}

	// FUNC-AUTH-005, FUNC-AUTH-006: 유효한 로그인만 접근을 허용하고 만료·무효 세션은 재인증으로 보냄.
	@Override
	public AuthorizationDecision authorize(Supplier<? extends Authentication> authentication,
			RequestAuthorizationContext context) {
		try {
			Authentication current = authentication.get();
			HttpSession session = context.getRequest().getSession(false);
			Instant now = Instant.now();
			if (resolveCurrentPrincipal(current, session, now) == null) {
				throw new InsufficientAuthenticationException("A valid login session is required");
			}

			session.setAttribute(LAST_AUTHENTICATED_AT, now);
			return new AuthorizationDecision(true);
		} catch (DataAccessException e) {
			return new AuthorizationDecision(false);
		}
	}

	// FUNC-AUTH-006: 발급에 실패한 세션을 요청에서 제거하고 Redis에서 폐기함.
	void discard(HttpSession session) {
		SecurityContextHolder.clearContext();
		if (session != null) {
			try {
				session.invalidate();
			} catch (DataAccessException | IllegalStateException ignored) {
				// 이미 폐기됐거나 Redis가 응답하지 않아도 실패한 세션을 응답에 발급하지 않음.
			}
		}
	}

	// FUNC-AUTH-005, FUNC-AUTH-006: 실제 세션과 유휴 만료 시각, 현재 계정의 상태와 버전을 확인함.
	private LoginSessionPrincipal resolveCurrentPrincipal(Authentication authentication, HttpSession session,
			Instant now) {
		if (session == null || authentication == null || !authentication.isAuthenticated()
				|| !(authentication.getPrincipal() instanceof LoginSessionPrincipal principal)
				|| !(session.getAttribute(LAST_AUTHENTICATED_AT) instanceof Instant lastAccess)
				|| !lastAccess.plus(LOGIN_IDLE_TIMEOUT).isAfter(now)
				|| !users.existsByIdAndStatusAndSessionVersion(principal.userId(), AccountStatus.ACTIVE,
						principal.sessionVersion())) {
			return null;
		}
		return principal;
	}
}
