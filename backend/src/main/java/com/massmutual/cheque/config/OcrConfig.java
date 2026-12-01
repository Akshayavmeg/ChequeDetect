package com.massmutual.cheque.config;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OcrConfig {

    /** One OCR job at a time (the AI service processes one image at a time anyway); at most 20 wait. More are refused as busy. */
    @Bean(destroyMethod = "shutdown")
    public ThreadPoolExecutor ocrExecutor() {
        return new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(20), r -> {
            Thread t = new Thread(r, "ocr-worker");
            t.setDaemon(true);
            return t;
        });
    }
}
