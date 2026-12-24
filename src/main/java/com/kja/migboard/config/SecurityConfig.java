package com.kja.migboard.config;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class SecurityConfig {
    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);
    @Bean
    SecurityFilterChain security(HttpSecurity http) throws Exception {
        return http.authorizeHttpRequests(a -> a
            .requestMatchers("/css/**","/vendor/**","/js/**","/login","/error").permitAll()
            .anyRequest().authenticated())
            .formLogin(Customizer.withDefaults())
            .logout(Customizer.withDefaults())
            .build();
    }
    @Bean
    UserDetailsService users(@Value("${MIGBOARD_BUSINESS_PASSWORD:}") String business,
                            @Value("${MIGBOARD_DA_PASSWORD:}") String da,
                            @Value("${MIGBOARD_ETL_PASSWORD:}") String etl) {
        var enc = new BCryptPasswordEncoder();
        return new InMemoryUserDetailsManager(
            User.withUsername("business").password(enc.encode(password("business", business))).roles("BUSINESS").build(),
            User.withUsername("da").password(enc.encode(password("da", da))).roles("DA").build(),
            User.withUsername("etl").password(enc.encode(password("etl", etl))).roles("ETL").build());
    }
    private String password(String name, String provided) {
        if (!provided.isBlank()) return provided;
        String generated = UUID.randomUUID().toString();
        log.info("Local demo login: {} / {} (set MIGBOARD_*_PASSWORD to customize)", name, generated);
        return generated;
    }
}
