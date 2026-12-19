package com.berthline.fare.application;

import com.berthline.fare.FareApi;
import com.berthline.fare.domain.FareCalculator;
import com.berthline.fare.domain.FareError;
import com.berthline.fare.domain.FareRules;
import com.berthline.fare.infrastructure.FareRuleStore;
import com.berthline.shared.error.ApiException;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FareService implements FareApi {

    private final FareRuleStore rules;

    FareService(FareRuleStore rules) {
        this.rules = rules;
    }

    @Override
    @Transactional(readOnly = true)
    public FareQuote quote(FareRequest request) {
        FareRules active = rules.activeOn(request.journeyDate())
                .orElseThrow(() -> new ApiException(FareError.FARE_NOT_CONFIGURED,
                        "No fare rule set is active on " + request.journeyDate() + "."));
        return FareCalculator.quote(active, request);
    }

    @Transactional(readOnly = true)
    public List<FareRuleStore.RuleSetSummary> list() {
        return rules.list();
    }

    @Transactional(readOnly = true)
    public FareRules get(long id) {
        return rules.load(id).orElseThrow(() -> new ApiException(FareError.RULE_SET_NOT_FOUND, "No fare rule set with this id."));
    }
}
