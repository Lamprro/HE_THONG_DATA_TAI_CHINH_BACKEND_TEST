package com.hethongdata.taichinh.dto.user;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

public final class UserWatchlistDtos {
    private UserWatchlistDtos() {}

    public record WatchlistItem(
            @NotBlank @Pattern(regexp = "^[A-Z0-9._-]{1,20}$") String symbol,
            @NotBlank @Pattern(regexp = "^[A-Z0-9_-]{1,30}$") String exchange,
            @Size(max = 300) String companyName) {}

    public record WatchlistImportRequest(@NotNull @Size(max = 100) List<@NotNull @Valid WatchlistItem> items) {}

    public record WatchlistResponse(String mode, Integer ttlDays, List<WatchlistItem> items) {}
}
