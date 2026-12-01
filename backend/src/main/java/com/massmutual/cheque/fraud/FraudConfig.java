package com.massmutual.cheque.fraud;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class FraudConfig {

    /** One fraud analysis at a time (image analysis is CPU-bound); a few may wait. Separate from the OCR executor. */
    @Bean(destroyMethod = "shutdown")
    public ThreadPoolExecutor fraudExecutor() {
        return new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(10), r -> {
            Thread t = new Thread(r, "fraud-worker");
            t.setDaemon(true);
            return t;
        });
    }
}
