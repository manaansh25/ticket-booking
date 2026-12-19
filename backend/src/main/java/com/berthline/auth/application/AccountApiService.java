package com.berthline.auth.application;

import com.berthline.auth.AccountApi;
import com.berthline.auth.domain.AppUser;
import com.berthline.auth.infrastructure.AppUserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AccountApiService implements AccountApi {

    private final AppUserRepository users;

    AccountApiService(AppUserRepository users) {
        this.users = users;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isTatkalVerified(long userId) {
        return users.findById(userId).filter(AppUser::isActive).map(AppUser::isTatkalVerified).orElse(false);
    }

    @Override
    @Transactional(readOnly = true)
    public java.util.Optional<String> email(long userId) {
        return users.findById(userId).map(AppUser::getEmail);
    }
}
