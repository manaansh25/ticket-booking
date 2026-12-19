package com.berthline.railway.application;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ImportProperties.class, SearchProperties.class})
class RailwayConfig {
}
