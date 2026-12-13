package com._2m2s.algomalgo.global.config;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.endpoint.RestClientAuthorizationCodeTokenResponseClient;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.client.RestClient;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/** FUNC-AUTH-001, FUNC-AUTH-005 공개 경로와 인증 필수 경로를 정의한다. */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

	private final String[] allowedOrigins;

	public SecurityConfig(@Value("${app.cors.allowed-origins}") String[] allowedOrigins) {
		this.allowedOrigins = allowedOrigins;
	}

	@Bean
	public SecurityFilterChain filterChain(HttpSecurity http, Environment environment) throws Exception {
		http.csrf(AbstractHttpConfigurer::disable)
				.cors(cors -> cors.configurationSource(corsConfigurationSource()))
				.formLogin(AbstractHttpConfigurer::disable)
				.httpBasic(AbstractHttpConfigurer::disable)
				.logout(AbstractHttpConfigurer::disable)
				.authorizeHttpRequests(auth -> {
					auth.requestMatchers(HttpMethod.GET,
							"/oauth2/authorization/github",
							"/login/oauth2/code/github",
							"/actuator/health").permitAll();
					// FUNC-AUTH-008: 탈퇴 취소는 일반 로그인 대신 재인증 결과를 확인한다.
					auth.requestMatchers(HttpMethod.POST, "/api/auth/withdrawal/cancel").permitAll();

					if (environment.matchesProfiles("local")) {
						auth.requestMatchers(HttpMethod.GET, "/swagger-ui.html", "/swagger-ui/**",
								"/v3/api-docs", "/v3/api-docs/**").permitAll();
					}

					auth.anyRequest().authenticated();
				});
		return http.build();
	}

	// FUNC-AUTH-002: 인가 코드와 PKCE 검증값을 제공자 토큰 엔드포인트로 전송하는 클라이언트임.
	@Bean
	public OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> authorizationCodeTokenClient() {
		return new RestClientAuthorizationCodeTokenResponseClient();
	}

	// FUNC-AUTH-002: GitHub 공개 프로필 조회에 사용하는 HTTP 클라이언트임.
	@Bean
	public RestClient githubProfileRestClient() {
		return RestClient.create();
	}

	@Bean
	public CorsConfigurationSource corsConfigurationSource() {
		CorsConfiguration config = new CorsConfiguration();
		config.setAllowedOrigins(List.of(allowedOrigins));
		config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
		config.setAllowedHeaders(List.of("*"));
		config.setAllowCredentials(true);
		config.setMaxAge(3600L);

		UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
		source.registerCorsConfiguration("/**", config);
		return source;
	}
}
