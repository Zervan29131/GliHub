package com.glihub.framework.filter;

import java.io.IOException;
import java.util.UUID;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * P1-05 Correlation Request Trace ID Filter (plain filter registered once in FilterConfig).
 */
public class TraceIdFilter extends OncePerRequestFilter
{
    public static final String HEADER_REQUEST_ID = "X-Request-Id";
    public static final String HEADER_CONTRACT_VERSION = "X-Contract-Version";
    public static final String CONTRACT_VERSION = "3.0";
    public static final String MDC_KEY = "traceId";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException
    {
        String incoming = request.getHeader(HEADER_REQUEST_ID);
        String traceId = (incoming != null && !incoming.isBlank() && incoming.length() <= 64)
                ? incoming.replaceAll("[^a-zA-Z0-9._-]", "")
                : UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        if (traceId.isBlank())
        {
            traceId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        }
        MDC.put(MDC_KEY, traceId);
        response.setHeader(HEADER_REQUEST_ID, traceId);
        response.setHeader(HEADER_CONTRACT_VERSION, CONTRACT_VERSION);
        try
        {
            filterChain.doFilter(request, response);
        }
        finally
        {
            MDC.remove(MDC_KEY);
        }
    }
}
