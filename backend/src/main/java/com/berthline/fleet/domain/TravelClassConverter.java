package com.berthline.fleet.domain;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** Stores TravelClass by its code ("3A"), matching the travel_class table. */
@Converter(autoApply = true)
public class TravelClassConverter implements AttributeConverter<TravelClass, String> {

    @Override
    public String convertToDatabaseColumn(TravelClass value) {
        return value == null ? null : value.code();
    }

    @Override
    public TravelClass convertToEntityAttribute(String code) {
        return code == null ? null : TravelClass.fromCode(code);
    }
}
