package fr.ynov.shop.catalog;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("catalog")
public record CatalogProperties(@DefaultValue("0s") Duration simulatedLatency) {
}
