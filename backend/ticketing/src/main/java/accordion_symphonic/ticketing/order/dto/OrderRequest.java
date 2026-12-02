package accordion_symphonic.ticketing.order.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;

import java.util.List;

public record OrderRequest(

        @Email
        @NotBlank
        String customerEmail,

        @NotEmpty
        List<@Valid OrderItemRequest> items
) {
}
