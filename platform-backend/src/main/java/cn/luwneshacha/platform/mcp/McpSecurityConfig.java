package cn.luwneshacha.platform.mcp;

import cn.luwneshacha.platform.account.UserRepository;
import cn.luwneshacha.platform.auth.SecurityResponses;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;

@Configuration
public class McpSecurityConfig {
  @Bean
  @Order(1)
  SecurityFilterChain mcpSecurityFilterChain(
      HttpSecurity http,
      McpApiKeyRepository keys,
      UserRepository users,
      SecurityResponses responses) throws Exception {
    return http
        .securityMatcher("/api/mcp", "/api/mcp/**")
        .formLogin(AbstractHttpConfigurer::disable)
        .httpBasic(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .requestCache(AbstractHttpConfigurer::disable)
        .csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .addFilterBefore(new McpApiKeyAuthFilter(keys, users, responses), AnonymousAuthenticationFilter.class)
        .exceptionHandling(errors -> errors
            .authenticationEntryPoint((request, response, error) ->
                responses.write(response, 401, "INVALID_API_KEY", "请提供有效的 Bearer API Key"))
            .accessDeniedHandler((request, response, error) ->
                responses.write(response, 403, "FORBIDDEN", "无权访问 MCP 接口")))
        .authorizeHttpRequests(auth -> auth.anyRequest().authenticated())
        .build();
  }
}
