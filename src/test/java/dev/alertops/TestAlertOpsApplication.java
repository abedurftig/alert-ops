package dev.alertops;

import org.springframework.boot.SpringApplication;

public class TestAlertOpsApplication {

	public static void main(String[] args) {
		SpringApplication.from(AlertOpsApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
