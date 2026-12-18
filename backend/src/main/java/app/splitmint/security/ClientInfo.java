package app.splitmint.security;

import jakarta.servlet.http.HttpServletRequest;

public final class ClientInfo {
    private ClientInfo() {}

    /** Remote address as seen by the servlet container. Behind a proxy, enable FORWARD_HEADERS=native. */
    public static String ip(HttpServletRequest req) {
        String ip = req.getRemoteAddr();
        return ip == null ? "unknown" : (ip.length() > 64 ? ip.substring(0, 64) : ip);
    }

    public static String userAgent(HttpServletRequest req) {
        String ua = req.getHeader("User-Agent");
        if (ua == null) return null;
        ua = ua.replaceAll("\\p{Cntrl}", "");
        return ua.length() > 255 ? ua.substring(0, 255) : ua;
    }
}
