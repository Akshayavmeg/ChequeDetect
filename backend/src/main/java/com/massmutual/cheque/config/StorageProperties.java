package com.massmutual.cheque.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** root: directory for uploaded files (outside any web root). maxFileBytes: server-side size cap. */
@ConfigurationProperties(prefix = "app.storage")
public record StorageProperties(String root, long maxFileBytes) {}
