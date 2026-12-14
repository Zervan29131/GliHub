package com.glihub.ehs;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;
import com.glihub.common.annotation.Anonymous;
import com.glihub.common.config.GliHubConfig;
import com.glihub.common.utils.SecurityUtils;
import com.glihub.common.utils.spring.SpringUtils;
import com.glihub.framework.aspectj.DataSourceAspect;
import com.glihub.framework.config.properties.PermitAllUrlProperties;
import com.glihub.framework.interceptor.RepeatSubmitInterceptor;
import com.glihub.framework.manager.AsyncManager;
import com.glihub.framework.security.filter.JwtAuthenticationTokenFilter;
import com.glihub.framework.security.handle.LogoutSuccessHandlerImpl;

/**
 * P1 后端依赖注入、Spring 生命周期、过滤器去重与事务契约回归测试（覆盖 DI-01 ~ DI-08）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
public class BackendDependencyInjectionTest
{
    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private PermitAllUrlProperties permitAllUrlProperties;

    @Autowired
    private BCryptPasswordEncoder passwordEncoder;

    @Test
    public void testSourceHygieneZeroFieldInjectionNoControllerDaoAndTxRollback() throws Exception
    {
        Path javaRoot = Path.of("src/main/java").toAbsolutePath().normalize();
        assertTrue(Files.isDirectory(javaRoot), "src/main/java must exist");

        Pattern fieldOrSetterInjection = Pattern.compile("@(Autowired|Resource)\\b");
        Pattern bareTransactional = Pattern.compile("@Transactional(?!\\s*\\([^)]*rollbackFor)");
        Pattern controllerDaoPattern = Pattern.compile("\\b(\\w*Mapper|JdbcTemplate)\\b\\s+\\w+\\s*[;,)\\n]");

        try (Stream<Path> files = Files.walk(javaRoot))
        {
            List<Path> javaFiles = files.filter(p -> p.toString().endsWith(".java")).sorted().toList();
            assertFalse(javaFiles.isEmpty());
            for (Path p : javaFiles)
            {
                String content = Files.readString(p, StandardCharsets.UTF_8);
                String rel = javaRoot.relativize(p).toString().replace('\\', '/');
                assertFalse(fieldOrSetterInjection.matcher(content).find(),
                        "禁止保留 @Autowired/@Resource 字段/方法注入: " + rel);

                Matcher txMatcher = bareTransactional.matcher(content);
                assertFalse(txMatcher.find(),
                        "@Transactional 必须显式声明 rollbackFor: " + rel);

                if (rel.contains("/web/controller/"))
                {
                    assertFalse(controllerDaoPattern.matcher(content).find(),
                            "Controller 禁止直接注入 Mapper 或 JdbcTemplate: " + rel);
                }
            }
        }
    }

    @Test
    public void testBeanLifecycleFilterDeduplicationAndAopSafety() throws Exception
    {
        // DI-01: Bound GliHubConfig bean matches static accessor view
        GliHubConfig configBean = applicationContext.getBean(GliHubConfig.class);
        assertSame(configBean, GliHubConfig.getInstance());

        // DI-05: No standalone CorsFilter servlet bean & JwtAuthenticationTokenFilter outer registration disabled
        assertTrue(applicationContext.getBeansOfType(CorsFilter.class).isEmpty());
        assertFalse(applicationContext.getBeansOfType(CorsConfigurationSource.class).isEmpty());

        @SuppressWarnings("unchecked")
        FilterRegistrationBean<JwtAuthenticationTokenFilter> jwtReg = applicationContext.getBean(
                "jwtAuthenticationTokenFilterRegistration", FilterRegistrationBean.class);
        assertFalse(jwtReg.isEnabled(), "JwtAuthenticationTokenFilter 必须关闭 Servlet 容器自动重复注册");

        // DI-07: Mis-annotations fixed & shared password encoder reused
        assertNull(RepeatSubmitInterceptor.class.getAnnotation(Component.class));
        assertNull(LogoutSuccessHandlerImpl.class.getAnnotation(Configuration.class));
        assertNotNull(LogoutSuccessHandlerImpl.class.getAnnotation(Component.class));
        assertSame(SecurityUtils.getPasswordEncoder(), passwordEncoder);

        // DI-07: getAopProxy safe fallback outside AOP proxy
        Object plain = new Object();
        assertSame(plain, SpringUtils.getAopProxy(plain));

        // DI-08: DataSourceAspect disabled when DynamicDataSource is absent
        Map<String, DataSourceAspect> dsAspects = applicationContext.getBeansOfType(DataSourceAspect.class);
        assertTrue(dsAspects.isEmpty(), "未注册 DynamicDataSource 时不应激活 DataSourceAspect");

        // DI-03: AsyncManager lazy access works safely
        assertNotNull(AsyncManager.me());

        // DI-04: Metadata-only @Anonymous scan normalizes path variables
        Set<String> resolved = new LinkedHashSet<>();
        permitAllUrlProperties.collectAnonymousUrls(SyntheticAnonymousController.class, resolved);
        assertTrue(resolved.contains("/synthetic/public/*"));
        assertTrue(resolved.contains("/synthetic/detail"));

        // CORS preflight handled through Spring Security CorsConfigurationSource
        mockMvc.perform(options("/login")
                        .header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"));
    }

    @RestController
    @RequestMapping("/synthetic")
    private static final class SyntheticAnonymousController
    {
        @Anonymous
        @GetMapping({ "/public/{id}", "/detail" })
        public String handle()
        {
            return "ok";
        }
    }
}
