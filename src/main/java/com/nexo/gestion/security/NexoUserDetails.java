package com.nexo.gestion.security;

import java.util.Collection;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.User;

/** Carries the database identity independently of a mutable login name. */
public final class NexoUserDetails extends User {
    private final Long userId;

    public NexoUserDetails(Long userId, String username, String password, boolean unlocked,
                           Collection<? extends GrantedAuthority> authorities) {
        super(username, password, true, true, true, unlocked, authorities);
        this.userId = userId;
    }

    public Long userId() { return userId; }
}
