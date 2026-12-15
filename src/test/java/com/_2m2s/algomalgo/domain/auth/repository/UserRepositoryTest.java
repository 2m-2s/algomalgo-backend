package com._2m2s.algomalgo.domain.auth.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com._2m2s.algomalgo.domain.auth.entity.AccountStatus;
import com._2m2s.algomalgo.domain.auth.entity.User;
import com._2m2s.algomalgo.global.config.JpaAuditingConfig;
import jakarta.persistence.EntityManager;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaAuditingConfig.class)
class UserRepositoryTest {

	@Autowired
	private UserRepository users;

	@Autowired
	private EntityManager entityManager;

	// FUNC-AUTH-002, FUNC-AUTH-003: 실제 DB에서 계정 상태, 기본값, GitHub ID 조회를 확인함.
	@Test
	void savesAndFindsAccountByGithubId() {
		long githubId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
		User saved = users.saveAndFlush(new User(githubId, "example-user", "https://example.test/avatar.png", null));
		entityManager.clear();

		User found = users.findByGithubId(githubId).orElseThrow();

		assertEquals(saved.getId(), found.getId());
		assertEquals("example-user", found.getNickname());
		assertEquals(AccountStatus.ACTIVE, found.getStatus());
		assertEquals(0L, found.getSessionVersion());
		assertEquals(0L, found.getActiveLeaseVersion());
		assertEquals(0L, found.getLearningSourceVersion());
		assertNull(found.getEmail());
		assertNotNull(found.getCreatedAt());
		assertNotNull(found.getUpdatedAt());
	}

	// FUNC-AUTH-003: DB의 유일성 제약이 같은 GitHub 계정의 중복 등록을 막는지 확인함.
	@Test
	void rejectsDuplicateGithubId() {
		long githubId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
		users.saveAndFlush(new User(githubId, "example-user", "https://example.test/avatar.png", null));

		assertThrows(DataIntegrityViolationException.class,
				() -> users.saveAndFlush(new User(githubId, "duplicate", "https://example.test/avatar.png", null)));
	}
}
