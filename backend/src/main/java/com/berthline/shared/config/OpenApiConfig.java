package com.berthline.shared.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * API documentation. Every operation requires a bearer token unless its controller
 * says otherwise with an empty {@code @SecurityRequirements}. This only describes the
 * rules; {@link SecurityConfig} is what enforces them.
 */
@Configuration(proxyBeanMethods = false)
public class OpenApiConfig {

    private static final String BEARER = "bearerAuth";

    @Bean
    OpenAPI berthlineOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Berthline API")
                        .version("v1")
                        .description("""
                                Railway reservation **simulation**. Not affiliated with Indian Railways or IRCTC.

                                To call protected endpoints: run **Register** or **Login**, copy `accessToken` \
                                from the response, click **Authorize** and paste it.

                                Errors use `application/problem+json` with a stable `code` and a `requestId`."""))
                .components(new Components().addSecuritySchemes(BEARER, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER));
    }
}
