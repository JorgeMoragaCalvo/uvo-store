package org.uvo.uvostore.controller.order;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CheckoutCustomerRequest(
        @NotBlank @Email String email,
        @NotBlank String firstName,
        @NotBlank String lastName,
        @NotBlank String phone,
        // S12: opcional, para que la boleta salga a nombre del comprador. Lo valida el checkout (ChileanRut).
        @Size(max = 20) String taxId
) {
}
