package com.amillioncodelines.mypocket.walletcore.wallet.application;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OperationLimits.class)
class LimitsConfiguration {}
