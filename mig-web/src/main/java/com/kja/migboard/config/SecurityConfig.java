package com.kja.migboard.config;

import com.kja.migboard.account.AccountMapper;
import com.kja.migboard.account.AccountSessionFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class SecurityConfig {
    @Bean
    BCryptPasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
    @Bean
    SecurityFilterChain security(HttpSecurity http,AccountMapper accounts) throws Exception {
        return http.authorizeHttpRequests(a -> a
            .requestMatchers("/css/**","/vendor/**","/js/**","/login","/error").permitAll()
            .requestMatchers("/admin/**","/api/admin/**","/contracts/plans/**").hasRole("ADMIN")
            .requestMatchers("/etl/**", "/api/etl/**").hasRole("ADMIN")
            .anyRequest().authenticated())
            .addFilterBefore(new AccountSessionFilter(accounts),AuthorizationFilter.class)
            .formLogin(Customizer.withDefaults())
            .logout(Customizer.withDefaults())
            .build();
    }
}
