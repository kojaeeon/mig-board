package com.kja.migboard.account;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.web.filter.OncePerRequestFilter;

public class AccountSessionFilter extends OncePerRequestFilter {
    private final AccountMapper mapper;
    public AccountSessionFilter(AccountMapper mapper) { this.mapper=mapper; }
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain) throws ServletException,IOException {
        var auth=SecurityContextHolder.getContext().getAuthentication();
        if(auth!=null && auth.getPrincipal() instanceof AccountPrincipal principal) {
            var account=mapper.find(principal.accountId());
            if(account==null || !account.enabled() || account.deletedAt()!=null || account.version()!=principal.accountVersion()) {
                new SecurityContextLogoutHandler().logout(request,response,auth);
                if(request.getRequestURI().startsWith("/api/")) {
                    response.setStatus(401); response.setContentType("application/json;charset=UTF-8");
                    response.getWriter().write("{\"message\":\"계정 정보가 변경되었습니다. 다시 로그인하세요.\"}");
                } else response.sendRedirect("/login?expired");
                return;
            }
        }
        chain.doFilter(request,response);
    }
}
