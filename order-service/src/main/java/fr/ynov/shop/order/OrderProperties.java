package fr.ynov.shop.order;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("order")
public record OrderProperties(@DefaultValue("2s") Duration remoteCallTimeout) {
}
