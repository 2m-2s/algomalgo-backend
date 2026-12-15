package com._2m2s.algomalgo.domain.auth.entity;

/** FUNC-AUTH-002 PostgreSQL의 account_status 타입에 정의된 계정 상태를 나타냄. */
public enum AccountStatus {
	ACTIVE,
	WITHDRAWN,
	PURGING
}
