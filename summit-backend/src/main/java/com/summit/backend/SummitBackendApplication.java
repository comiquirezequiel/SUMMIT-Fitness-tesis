package com.summit.backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class SummitBackendApplication {

	public static void main(String[] args) {
		// Vencimientos, turnos de caja y tareas de medianoche se calculan con la hora de Argentina, tenga la zona que
		// tenga Windows (con -Dsummit.zona.respetar-sistema se usa la de Windows)
		if (System.getProperty("summit.zona.respetar-sistema") == null) {
			java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/Argentina/Buenos_Aires"));
		}
		SpringApplication.run(SummitBackendApplication.class, args);
	}

}
