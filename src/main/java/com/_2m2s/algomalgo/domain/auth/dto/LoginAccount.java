package com._2m2s.algomalgo.domain.auth.dto;

/** FUNC-AUTH-002, FUNC-AUTH-006 로그인 세션 발급에 필요한 서비스 사용자 ID와 세션 버전을 전달함. */
public record LoginAccount(long userId, long sessionVersion) {
}
