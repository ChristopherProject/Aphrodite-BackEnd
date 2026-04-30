package it.adrian.code.config;

import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.web.servlet.LocaleResolver;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.i18n.CookieLocaleResolver;
import org.springframework.web.servlet.i18n.LocaleChangeInterceptor;

import java.util.Locale;

/**
 * Internationalisation: resource bundles in {@code i18n/messages_*.properties},
 * locale carried by the {@code aphrodite_lang} cookie, switchable with the
 * {@code ?lang=} query parameter. Supported: it (default), en, ru.
 */
@Configuration
public class I18nConfig implements WebMvcConfigurer {

    public static final String LOCALE_COOKIE_NAME = "aphrodite_lang";

    /***
     *
     * @return the {@link MessageSource} bound to the i18n bundles. Falls back
     *         to the message code when a translation is missing so the UI is
     *         never empty.
     */
    @Bean
    public MessageSource messageSource() {
        ResourceBundleMessageSource source = new ResourceBundleMessageSource();
        source.setBasenames("i18n/messages");
        source.setDefaultEncoding("UTF-8");
        source.setUseCodeAsDefaultMessage(true);
        return source;
    }

    /***
     *
     * @return cookie-based locale resolver defaulting to Italian.
     */
    @Bean
    public LocaleResolver localeResolver() {
        CookieLocaleResolver resolver = new CookieLocaleResolver(LOCALE_COOKIE_NAME);
        resolver.setDefaultLocale(Locale.ITALIAN);
        resolver.setCookieMaxAge(java.time.Duration.ofDays(365));
        resolver.setCookiePath("/");
        resolver.setCookieHttpOnly(false);
        return resolver;
    }

    /***
     *
     * @return interceptor that switches the active locale when {@code ?lang=}
     *         is present on any request.
     */
    @Bean
    public LocaleChangeInterceptor localeChangeInterceptor() {
        LocaleChangeInterceptor interceptor = new LocaleChangeInterceptor();
        interceptor.setParamName("lang");
        return interceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(localeChangeInterceptor());
    }
}
