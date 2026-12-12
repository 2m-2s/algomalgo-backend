package com._2m2s.algomalgo.domain.auth.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class OAuthAttemptRepositoryTest {

	@Autowired
	private OAuthAttemptRepository repository;

	// FUNC-AUTH-001, FUNC-AUTH-002: 이전 시도와 다른 브라우저의 콜백 거절 및 재사용 방지를 확인함.
	@Test
	void latestAttemptCanOnlyBeConsumedOnceByItsBrowser() {
		String browserSessionId = UUID.randomUUID().toString();
		String otherBrowserSessionId = UUID.randomUUID().toString();

		repository.saveLatest(browserSessionId, "first-state", "first-request");
		repository.saveLatest(browserSessionId, "latest-state", "latest-request");

		assertEquals(Optional.empty(), repository.consume(browserSessionId, "first-state"));
		assertEquals(Optional.empty(), repository.consume(otherBrowserSessionId, "latest-state"));
		assertEquals(Optional.of("latest-request"), repository.consume(browserSessionId, "latest-state"));
		assertEquals(Optional.empty(), repository.consume(browserSessionId, "latest-state"));
	}
}
