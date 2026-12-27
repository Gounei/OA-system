package com.example.flowoa.security;

import java.io.IOException;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import com.example.flowoa.domain.Employee;
import com.example.flowoa.repository.EmployeeRepository;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

/**
 * 账号状态实时校验：管理员禁用账号或调整角色后，已有会话立即失效，无需等待退出登录。
 */
@Component
public class AccountStatusFilter extends OncePerRequestFilter {

    private final EmployeeRepository employeeRepository;

    public AccountStatusFilter(EmployeeRepository employeeRepository) {
        this.employeeRepository = employeeRepository;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof OaUserDetails principal) {
            Employee current = employeeRepository.findSessionById(principal.getId()).orElse(null);
            if (current == null || !principal.matchesSession(current)) {
                SecurityContextHolder.clearContext();
                HttpSession session = request.getSession(false);
                if (session != null) {
                    session.invalidate();
                }
                response.sendRedirect(request.getContextPath() + "/login?expired");
                return;
            }
            String path = request.getRequestURI().substring(request.getContextPath().length());
            if (current.isPasswordChangeRequired() && !path.equals("/profile")
                    && !path.equals("/profile/password") && !path.equals("/logout")) {
                response.sendRedirect(request.getContextPath() + "/profile");
                return;
            }
            var profile = new OaUserDetails(current);
            profile.eraseCredentials();
            request.setAttribute("currentProfile", profile);
        }
        filterChain.doFilter(request, response);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        String path = contextPath.isEmpty() ? uri : uri.substring(contextPath.length());
        return path.startsWith("/webjars/") || path.startsWith("/css/") || path.startsWith("/js/") || path.startsWith("/img/")
                || path.equals("/icons.svg") || path.equals("/favicon.svg")
                || path.equals("/login") || path.equals("/error");
    }
}
