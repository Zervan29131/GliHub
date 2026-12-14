package com.glihub.framework.config;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfigurationSource;
import com.glihub.common.core.domain.model.LoginUser;
import com.glihub.common.utils.SecurityUtils;
import com.glihub.framework.config.properties.PermitAllUrlProperties;
import com.glihub.framework.security.filter.JwtAuthenticationTokenFilter;
import com.glihub.framework.security.handle.AuthenticationEntryPointImpl;
import com.glihub.framework.security.handle.LogoutSuccessHandlerImpl;

@Configuration
@EnableMethodSecurity(prePostEnabled = true, securedEnabled = true)
public class SecurityConfig
{
    private final UserDetailsService userDetailsService;
    private final AuthenticationEntryPointImpl unauthorizedHandler;
    private final LogoutSuccessHandlerImpl logoutSuccessHandler;
    private final JwtAuthenticationTokenFilter authenticationTokenFilter;
    private final CorsConfigurationSource corsConfigurationSource;
    private final PermitAllUrlProperties permitAllUrl;

    public SecurityConfig(
            UserDetailsService userDetailsService,
            AuthenticationEntryPointImpl unauthorizedHandler,
            LogoutSuccessHandlerImpl logoutSuccessHandler,
            JwtAuthenticationTokenFilter authenticationTokenFilter,
            CorsConfigurationSource corsConfigurationSource,
            PermitAllUrlProperties permitAllUrl)
    {
        this.userDetailsService = userDetailsService;
        this.unauthorizedHandler = unauthorizedHandler;
        this.logoutSuccessHandler = logoutSuccessHandler;
        this.authenticationTokenFilter = authenticationTokenFilter;
        this.corsConfigurationSource = corsConfigurationSource;
        this.permitAllUrl = permitAllUrl;
    }

    @Bean
    public BCryptPasswordEncoder bCryptPasswordEncoder()
    {
        return SecurityUtils.getPasswordEncoder();
    }

    @Bean
    public FilterRegistrationBean<JwtAuthenticationTokenFilter> jwtAuthenticationTokenFilterRegistration(
            JwtAuthenticationTokenFilter filter)
    {
        FilterRegistrationBean<JwtAuthenticationTokenFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    public AuthenticationManager authenticationManager()
    {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(userDetailsService);
        provider.setPasswordEncoder(bCryptPasswordEncoder());
        return new ProviderManager(provider);
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception
    {
        http
            .csrf(AbstractHttpConfigurer::disable)
            .cors(cors -> cors.configurationSource(corsConfigurationSource))
            .headers(headers -> headers
                .cacheControl(HeadersConfigurer.CacheControlConfig::disable)
                .frameOptions(HeadersConfigurer.FrameOptionsConfig::disable))
            .exceptionHandling(ex -> ex.authenticationEntryPoint(unauthorizedHandler))
            .sessionManagement(sess -> sess.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> {
                for (String url : permitAllUrl.getUrls())
                {
                    auth.requestMatchers(url).permitAll();
                }
                auth.requestMatchers(
                        "/login",
                        "/register",
                        "/captchaImage",
                        "/ws/**",
                        "/ehs/edge/enroll",
                        "/ehs/edge/register",
                        "/ehs/edge/heartbeat",
                        "/ehs/edge/alerts/batch",
                        "/ehs/edge/config/**",
                        "/ehs/edge/ota/download/**",
                        "/actuator/health",
                        "/actuator/health/**",
                        "/actuator/info",
                        "/swagger-ui/**",
                        "/swagger-ui.html",
                        "/v3/api-docs/**"
                ).permitAll();
                auth.requestMatchers("/actuator/**").access((authentication, context) -> {
                    var a = authentication.get();
                    boolean allowed = a != null && a.isAuthenticated() && (
                            (a.getPrincipal() instanceof LoginUser lu && SecurityUtils.isAdmin(lu.getUserId()))
                            || a.getAuthorities().stream().anyMatch(g ->
                                    "ROLE_ADMIN".equalsIgnoreCase(g.getAuthority())
                                    || "admin".equalsIgnoreCase(g.getAuthority())));
                    return new AuthorizationDecision(allowed);
                });
                auth.requestMatchers(
                        HttpMethod.GET,
                        "/",
                        "/index.html",
                        "/favicon.ico",
                        "/profile/**",
                        "/ai-outputs/**",
                        "/sample-images/**",
                        "/edge-snaps/**"
                ).permitAll();
                auth.anyRequest().authenticated();
            })
            .logout(logout -> logout.logoutUrl("/logout").logoutSuccessHandler(logoutSuccessHandler))
            .addFilterBefore(authenticationTokenFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }
}
