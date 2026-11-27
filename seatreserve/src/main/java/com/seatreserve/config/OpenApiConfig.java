package com.seatreserve.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI seatReserveOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("seat-reserve API")
                        .description("Event seat reservation. Concurrent hold requests for the same seat "
                                + "never double-book it; see ReservationService.holdSeat and "
                                + "SeatRepository.findByIdForUpdate.")
                        .version("v0.1.0")
                        .contact(new Contact().name("seat-reserve")));
    }
}
