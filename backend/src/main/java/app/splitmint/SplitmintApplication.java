package app.splitmint;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class SplitmintApplication {
    public static void main(String[] args) {
        DatabaseUrl.apply(System.getenv(), System::setProperty);
        SpringApplication.run(SplitmintApplication.class, args);
    }
}
