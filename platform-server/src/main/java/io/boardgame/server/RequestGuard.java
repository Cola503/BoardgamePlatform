package io.boardgame.server;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** Same-origin browser requests only. No client-supplied proxy headers are trusted. */
@Component
final class RequestGuard extends OncePerRequestFilter {
    private static final class Bucket {
        final long until = System.currentTimeMillis() + 10_000;
        int count;
    }
    private final Map<String, Bucket> limits = new HashMap<>();
    private final String publicOrigin;

    RequestGuard(@Value("${platform.public-origin:}") String publicOrigin) {
        this.publicOrigin = publicOrigin;
        if (!publicOrigin.isEmpty() && !publicOrigin.matches("https://[a-zA-Z0-9.-]+(:[0-9]{1,5})?"))
            throw new IllegalArgumentException("Set platform.public-origin to a single HTTPS origin");
    }

    @Scheduled(fixedDelay = 10_000)
    synchronized void purge() {
        long now = System.currentTimeMillis();
        limits.values().removeIf(b -> b.until <= now);
    }

    synchronized boolean allow(String id, int max) {
        Bucket b = limits.get(id);
        if (b == null || b.until <= System.currentTimeMillis()) {
            b = new Bucket();
            limits.put(id, b);
        }
        return ++b.count <= max;
    }

    @Override protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws IOException, ServletException {
        res.setHeader("Cache-Control", "no-store");
        res.setHeader("X-Content-Type-Options", "nosniff");
        res.setHeader("Referrer-Policy", "same-origin");
        res.setHeader("Permissions-Policy", "microphone=(self), camera=()");
        res.setHeader("Content-Security-Policy", "default-src 'self'; style-src 'self' 'unsafe-inline'; " +
                "img-src 'self' data:; object-src 'none'; frame-ancestors 'none'; base-uri 'none'");
        String origin = req.getHeader("Origin");
        String expected = req.getScheme() + "://" + req.getHeader("Host");
        boolean wrongProxy = !publicOrigin.isEmpty() && !expected.equalsIgnoreCase(publicOrigin)
                && !req.getRequestURI().equals("/health");
        if (wrongProxy || (origin != null || req.getMethod().equals("POST")) && !expected.equals(origin)) {
            error(res, 403, "来源不符");
            return;
        }
        String path = req.getRequestURI();
        if (path.startsWith("/api/")) {
            String ip = req.getRemoteAddr();
            boolean audio = path.equals("/api/voice");
            if (!allow((audio ? "audio:" : "api:") + ip, audio ? 2000 : 400)
                    || path.equals("/api/create") && !allow("create:" + ip, 15)
                    || path.equals("/api/join") && !allow("join:" + ip, 40)) {
                error(res, 429, "请求过于频繁，稍候重试");
                return;
            }
        }
        chain.doFilter(req, res);
    }

    private void error(HttpServletResponse res, int status, String message) throws IOException {
        res.setStatus(status);
        res.setContentType("application/json;charset=UTF-8");
        res.getWriter().write("{\"error\":\"" + message + "\"}");
    }
}
