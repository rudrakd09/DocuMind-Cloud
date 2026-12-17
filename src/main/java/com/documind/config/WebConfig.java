package com.documind.config;

import com.documind.config.DocuMindProperties.Cors;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.time.Duration;

// Properties are enabled here, rather than on the application class, so web slice tests get them too.
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DocuMindProperties.class)
public class WebConfig implements WebMvcConfigurer {

    private final Cors cors;

    public WebConfig(DocuMindProperties properties) {
        this.cors = properties.cors();
    }

    /** Only needed when the frontend is hosted on a different origin, e.g. the Vite dev server. */
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        if (cors.allowedOrigins().isEmpty()) {
            return;
        }
        registry.addMapping("/api/**")
                .allowedOrigins(cors.allowedOrigins().toArray(String[]::new))
                .allowedMethods("GET", "POST", "DELETE", "OPTIONS")
                .allowedHeaders("Content-Type", ApiKeyFilter.HEADER)
                .maxAge(3600);
    }

    /** Vite fingerprints everything under /assets, so those files can be cached forever. */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/assets/**")
                .addResourceLocations("classpath:/static/assets/")
                .setCacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable());
    }
}
