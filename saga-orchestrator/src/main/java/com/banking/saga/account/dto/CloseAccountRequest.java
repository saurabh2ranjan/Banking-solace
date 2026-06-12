package com.banking.saga.account.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class CloseAccountRequest {

    @NotBlank
    private String reason;
}
