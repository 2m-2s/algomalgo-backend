package com._2m2s.algomalgo.domain.auth.repository;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

/** FUNC-AUTH-001, FUNC-AUTH-002 브라우저별 OAuth 시도를 Redis에 저장하고 일회성으로 관리함. */
@Repository
public class OAuthAttemptRepository {

	private static final String KEY_PREFIX = "algomalgo:auth:oauth-attempt:";
	private static final Duration ATTEMPT_TTL = Duration.ofMinutes(5);

	private static final RedisScript<Long> SAVE_LATEST = RedisScript.of("""
			redis.call('DEL', KEYS[1])
			redis.call('HSET', KEYS[1], 'state', ARGV[1], 'request', ARGV[2])
			redis.call('EXPIRE', KEYS[1], ARGV[3])
			return 1
			""", Long.class);

	private static final RedisScript<String> MATCH_REQUEST = RedisScript.of("""
			if redis.call('HGET', KEYS[1], 'state') ~= ARGV[1] then
				return nil
			end
			local request = redis.call('HGET', KEYS[1], 'request')
			if ARGV[2] == 'true' then
				redis.call('HDEL', KEYS[1], 'request')
			end
			return request or nil
			""", String.class);

	private static final RedisScript<Long> CLAIM_ISSUANCE = RedisScript.of("""
			if redis.call('HGET', KEYS[1], 'state') ~= ARGV[1] or redis.call('HEXISTS', KEYS[1], 'request') == 1 then
				return 0
			end
			return redis.call('DEL', KEYS[1])
			""", Long.class);

	private final StringRedisTemplate redis;

	public OAuthAttemptRepository(StringRedisTemplate redis) {
		this.redis = redis;
	}

	// FUNC-AUTH-001: 같은 브라우저의 이전 시도를 교체하고 최신 시도를 5분간 저장함.
	public void saveLatest(String browserSessionId, String state, String authorizationRequest) {
		redis.execute(SAVE_LATEST, List.of(KEY_PREFIX + browserSessionId), state, authorizationRequest,
				Long.toString(ATTEMPT_TTL.toSeconds()));
	}

	// FUNC-AUTH-002: 세션과 state가 일치하는 최신 요청을 소모 없이 조회함.
	public Optional<String> load(String browserSessionId, String state) {
		return findMatching(browserSessionId, state, false);
	}

	// FUNC-AUTH-002: 세션과 state가 일치하는 최신 요청을 원자적으로 한 번만 가져옴.
	public Optional<String> consume(String browserSessionId, String state) {
		return findMatching(browserSessionId, state, true);
	}

	// FUNC-AUTH-002: 이미 소모된 요청도 만료 전 최신 시도인지 state 표식으로 확인함.
	public boolean isLatest(String browserSessionId, String state) {
		return browserSessionId != null && state != null
				&& state.equals(redis.<String, String>opsForHash().get(KEY_PREFIX + browserSessionId, "state"));
	}

	// FUNC-AUTH-002, FUNC-AUTH-006: 이미 소모한 최신 시도의 세션 발급 자격을 원자적으로 한 번만 사용함.
	public boolean claimSessionIssuance(String browserSessionId, String state) {
		return Long.valueOf(1).equals(redis.execute(CLAIM_ISSUANCE, List.of(KEY_PREFIX + browserSessionId), state));
	}

	private Optional<String> findMatching(String browserSessionId, String state, boolean consume) {
		if (browserSessionId == null || state == null || state.isBlank()) {
			return Optional.empty();
		}

		String request = redis.execute(MATCH_REQUEST, List.of(KEY_PREFIX + browserSessionId), state,
				Boolean.toString(consume));
		return Optional.ofNullable(request);
	}
}
