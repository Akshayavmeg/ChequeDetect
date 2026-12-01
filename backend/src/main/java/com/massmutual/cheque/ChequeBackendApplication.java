package com.massmutual.cheque;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class ChequeBackendApplication {

	public static void main(String[] args) {
		SpringApplication.run(ChequeBackendApplication.class, args);
	}

}
