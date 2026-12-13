package net.doudegua.agent;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import net.doudegua.utils.Const;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 内部接口的服务令牌校验。
 * <p>
 * 背景：agent 异步执行时没有用户 JWT。它调后端接口的身份是"后端自己的服务身份"，
 * 不是某个用户 —— 用户归属记录在 db_agent_task.user_id 里，由业务侧审计。
 * 所以内部接口用一条固定服务令牌，和用户认证体系完全分开。
 * <p>
 * 拦 {@code /internal/agent/**} 与压测用的 {@code /internal/bench/**}，其它路径原样放行。它是普通 Servlet Filter，
 * 排在安全链之前：内部接口在 SecurityConfiguration 里是 permitAll，
 * 鉴权只在这一层做，和用户 JWT 体系互不影响。
 * <p>
 * 令牌为空时一律拒绝（fail closed）：没配就等于内部接口关闭，不会因为漏配
 * 变成"无鉴权也能调"。
 */
@Component
@Order(Const.ORDER_CORS - 10)
public class AgentInternalAuthFilter extends OncePerRequestFilter {

    private static final String HEADER = "X-Agent-Token";
    private static final String[] PREFIXES = {"/internal/agent/", "/internal/bench/"};

    @Value("${agent.dsh.service-token:}")
    private String expectedToken;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        for (String prefix : PREFIXES) {
            if (uri.startsWith(prefix)) {
                return false;
            }
        }
        return true;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String presented = request.getHeader(HEADER);
        if (expectedToken == null || expectedToken.isBlank() || !constantTimeEquals(expectedToken, presented)) {
            response.setStatus(401);
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"code\":401,\"data\":null,\"message\":\"内部接口令牌无效\"}");
            return;
        }
        filterChain.doFilter(request, response);
    }

    /** 定长比较，避免用字符串相等时泄露前缀信息 */
    private static boolean constantTimeEquals(String expected, String presented) {
        if (presented == null) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                presented.getBytes(StandardCharsets.UTF_8));
    }
}
