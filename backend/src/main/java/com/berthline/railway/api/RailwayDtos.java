package com.berthline.railway.api;

import com.berthline.railway.domain.Station;
import com.berthline.railway.domain.Train;
import com.berthline.railway.domain.TrainCategory;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;

/** Request and response bodies of the admin station and train endpoints. */
final class RailwayDtos {

    private RailwayDtos() {
    }

    record CreateStationRequest(
            @NotBlank @Pattern(regexp = "^[A-Za-z0-9]{2,8}$", message = "must be 2 to 8 letters or digits") String code,
            @NotBlank @Size(max = 100) String name,
            @Size(max = 60) String state,
            @DecimalMin("-90") @DecimalMax("90") BigDecimal latitude,
            @DecimalMin("-180") @DecimalMax("180") BigDecimal longitude) {
    }

    /** Replaces the editable fields. The code is fixed once created. */
    record UpdateStationRequest(
            @NotBlank @Size(max = 100) String name,
            @Size(max = 60) String state,
            @DecimalMin("-90") @DecimalMax("90") BigDecimal latitude,
            @DecimalMin("-180") @DecimalMax("180") BigDecimal longitude,
            @NotNull Boolean active,
            @NotNull Integer version) {
    }

    record StationResponse(Long id, String code, String name, String state, BigDecimal latitude,
            BigDecimal longitude, boolean active, int version, Instant createdAt, Instant updatedAt) {

        static StationResponse from(Station s) {
            return new StationResponse(s.getId(), s.getCode(), s.getName(), s.getState(), s.getLatitude(),
                    s.getLongitude(), s.isActive(), s.getVersion(), s.getCreatedAt(), s.getUpdatedAt());
        }
    }

    record CreateTrainRequest(
            @NotBlank @Pattern(regexp = "^[0-9]{4,5}$", message = "must be 4 or 5 digits") String number,
            @NotBlank @Size(max = 100) String name,
            @NotNull TrainCategory category) {
    }

    /** Replaces the editable fields. The number is fixed once created. */
    record UpdateTrainRequest(
            @NotBlank @Size(max = 100) String name,
            @NotNull TrainCategory category,
            @NotNull Boolean active,
            @NotNull Integer version) {
    }

    record TrainResponse(Long id, String number, String name, TrainCategory category, boolean active,
            int version, Instant createdAt, Instant updatedAt) {

        static TrainResponse from(Train t) {
            return new TrainResponse(t.getId(), t.getNumber(), t.getName(), t.getCategory(), t.isActive(),
                    t.getVersion(), t.getCreatedAt(), t.getUpdatedAt());
        }
    }
}
