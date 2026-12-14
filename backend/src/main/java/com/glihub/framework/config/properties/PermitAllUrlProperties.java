package com.glihub.framework.config.properties;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.apache.commons.lang3.RegExUtils;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Controller;
import org.springframework.util.ClassUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import com.glihub.common.annotation.Anonymous;

@Component
public class PermitAllUrlProperties implements InitializingBean, ApplicationContextAware
{
    private static final Pattern PATTERN = Pattern.compile("\\{(.*?)\\}");
    private static final String ASTERISK = "*";

    private ApplicationContext applicationContext;
    private List<String> urls = new ArrayList<>();

    @Override
    public void afterPropertiesSet()
    {
        if (applicationContext == null)
        {
            return;
        }
        Set<String> resolved = new LinkedHashSet<>();
        String[] controllerBeans = applicationContext.getBeanNamesForAnnotation(Controller.class);
        for (String beanName : controllerBeans)
        {
            // allowFactoryBeanInit = false avoids prematurely instantiating controller/service beans during security setup.
            Class<?> rawType = applicationContext.getType(beanName, false);
            if (rawType == null)
            {
                continue;
            }
            Class<?> beanType = ClassUtils.getUserClass(rawType);
            collectAnonymousUrls(beanType, resolved);
        }
        this.urls = new ArrayList<>(resolved);
    }

    public void collectAnonymousUrls(Class<?> beanType, Set<String> target)
    {
        if (beanType == null)
        {
            return;
        }
        Anonymous controllerAnon = AnnotationUtils.findAnnotation(beanType, Anonymous.class);
        RequestMapping classMapping = AnnotatedElementUtils.findMergedAnnotation(beanType, RequestMapping.class);
        String[] classPrefixes = (classMapping != null && classMapping.path().length > 0)
                ? classMapping.path()
                : new String[] { "" };

        for (Method method : beanType.getDeclaredMethods())
        {
            Anonymous methodAnon = AnnotationUtils.findAnnotation(method, Anonymous.class);
            if (controllerAnon == null && methodAnon == null)
            {
                continue;
            }
            RequestMapping methodMapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
            if (methodMapping == null)
            {
                continue;
            }
            String[] methodPaths = methodMapping.path().length > 0 ? methodMapping.path() : new String[] { "" };
            for (String prefix : classPrefixes)
            {
                for (String sub : methodPaths)
                {
                    String fullPath = normalizeUrl(prefix, sub);
                    target.add(RegExUtils.replaceAll(fullPath, PATTERN, ASTERISK));
                }
            }
        }
    }

    private static String normalizeUrl(String prefix, String sub)
    {
        String p = prefix == null ? "" : prefix.trim();
        String s = sub == null ? "" : sub.trim();
        String combined = (p.startsWith("/") || p.isEmpty() ? p : "/" + p)
                + (s.isEmpty() ? "" : (s.startsWith("/") ? s : "/" + s));
        combined = combined.replaceAll("/+", "/");
        return combined.isEmpty() ? "/" : combined;
    }

    @Override
    public void setApplicationContext(ApplicationContext context) throws BeansException
    {
        this.applicationContext = context;
    }

    public List<String> getUrls()
    {
        return urls;
    }

    public void setUrls(List<String> urls)
    {
        this.urls = urls;
    }
}
