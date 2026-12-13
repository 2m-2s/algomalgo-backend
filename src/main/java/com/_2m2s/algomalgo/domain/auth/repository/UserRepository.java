package com._2m2s.algomalgo.domain.auth.repository;

import com._2m2s.algomalgo.domain.auth.entity.User;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** FUNC-AUTH-002 서비스 계정의 영속화와 GitHub ID 조회를 담당함. */
public interface UserRepository extends JpaRepository<User, Long> {

	// FUNC-AUTH-002: 검증된 GitHub 고유 ID와 연결된 서비스 계정을 조회함.
	Optional<User> findByGithubId(long githubId);
}
