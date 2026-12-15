package com._2m2s.algomalgo.domain.auth.dto;

import java.io.Serial;
import java.io.Serializable;
import java.security.Principal;
import java.time.Instant;
import java.util.UUID;

/** FUNC-AUTH-006 Redis 로그인 세션에 저장하는 서비스 사용자와 기기 정보임. */
public record LoginSessionPrincipal(long userId, long sessionVersion, UUID managementId, Instant issuedAt,
		String userAgent) implements Principal, Serializable {

	@Serial
	private static final long serialVersionUID = 1L;

	// FUNC-AUTH-006: Spring Security에서 서비스 사용자 ID를 인증 이름으로 사용함.
	@Override
	public String getName() {
		return Long.toString(userId);
	}

	@Override
	public String toString() {
		return "LoginSessionPrincipal[userId=" + userId + "]";
	}
}
