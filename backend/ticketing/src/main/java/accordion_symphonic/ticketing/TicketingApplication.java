package accordion_symphonic.ticketing;

import accordion_symphonic.ticketing.bank.dto.BankTransferProperties;
import accordion_symphonic.ticketing.order.dto.OrderProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableConfigurationProperties({OrderProperties.class, BankTransferProperties.class})
@EnableScheduling
public class TicketingApplication {

    public static void main(String[] args) {
        SpringApplication.run(TicketingApplication.class, args);
    }

}
