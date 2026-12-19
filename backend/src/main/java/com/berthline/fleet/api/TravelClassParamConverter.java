package com.berthline.fleet.api;

import com.berthline.fleet.domain.TravelClass;
import org.springframework.core.convert.converter.Converter;
import org.springframework.stereotype.Component;

/** Lets query parameters use class codes ("3A"), as JSON does, instead of enum names ("AC3"). */
@Component
class TravelClassParamConverter implements Converter<String, TravelClass> {

    @Override
    public TravelClass convert(String code) {
        return TravelClass.fromCode(code.strip());
    }
}
