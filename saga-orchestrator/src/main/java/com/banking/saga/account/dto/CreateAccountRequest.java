package com.banking.saga.account.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;

@Data
public class CreateAccountRequest {

    @NotBlank
    private String customerName;

    @NotBlank
    @Email
    private String email;

    @NotBlank
    private String accountType;  // CHECKING, SAVINGS, BUSINESS

    @NotNull
    @DecimalMin("0.00")
    private BigDecimal initialBalance;
}
