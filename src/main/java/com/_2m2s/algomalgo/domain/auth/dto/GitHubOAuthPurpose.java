package com._2m2s.algomalgo.domain.auth.dto;

/** FUNC-AUTH-001, FUNC-AUTH-002 인증 시작과 콜백에서 사용하는 GitHub OAuth 목적임. */
public enum GitHubOAuthPurpose {
	LOGIN,
	WITHDRAWAL_CANCEL,
	REPOSITORY_CONNECT
}
