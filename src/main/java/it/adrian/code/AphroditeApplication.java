package it.adrian.code;

import it.adrian.code.config.AphroditeProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.support.SpringBootServletInitializer;

/**
 * Spring Boot entry point. Extends {@link SpringBootServletInitializer} so the
 * WAR can also be deployed on an external servlet container if needed (JSP
 * support requires WAR packaging anyway).
 */
@SpringBootApplication
@org.springframework.scheduling.annotation.EnableScheduling
@EnableConfigurationProperties(AphroditeProperties.class)
public class AphroditeApplication extends SpringBootServletInitializer {

    @Override
    protected SpringApplicationBuilder configure(SpringApplicationBuilder application) {
        return application.sources(AphroditeApplication.class);
    }

    public static void main(String[] args) {
        if (args.length == 1 && "--import-local-media".equals(args[0])) {
            it.adrian.code.service.LegacyMediaImport.runOffline();
            return;
        }
        SpringApplication.run(AphroditeApplication.class, args);
    }
}
