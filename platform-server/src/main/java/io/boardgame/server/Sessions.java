package io.boardgame.server;

import io.boardgame.core.Invalid;
import jakarta.servlet.http.*;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Duration;
import java.util.HexFormat;
import java.util.regex.Pattern;

final class Sessions {
    private static final String COOKIE = "avalon_session";
    private static final Pattern FORMAT = Pattern.compile("[a-f0-9]{64}");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();

    private static String find(HttpServletRequest req) {
        if (req.getCookies() != null) {
            for (Cookie cookie : req.getCookies())
                if (COOKIE.equals(cookie.getName()) && FORMAT.matcher(cookie.getValue()).matches())
                    return cookie.getValue();
        }
        return null;
    }

    static void open(HttpServletRequest req, HttpServletResponse res) {
        if (find(req) != null) return;
        byte[] secret = new byte[32];
        RANDOM.nextBytes(secret);
        var cookie = ResponseCookie.from(COOKIE, HEX.formatHex(secret)).path("/").httpOnly(true)
                .secure(req.isSecure()).sameSite("Lax").maxAge(Duration.ofDays(7)).build();
        res.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    static String key(HttpServletRequest req) {
        String secret = find(req);
        if (secret == null) throw new Invalid("浏览器会话已过期，请刷新");
        try {
            return HEX.formatHex(MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
