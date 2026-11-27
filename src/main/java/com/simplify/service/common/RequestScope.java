package com.simplify.service.common;

import com.simplify.config.JwtAuthenticationDetails;
import com.simplify.entity.User;
import com.simplify.service.user.CurrentUserService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

/**
 * Who is calling and which district they may work in.
 * Used by the Aurora v2 endpoints (family contacts, senior readiness, accelerated instruction).
 */
@Service
public class RequestScope {

    private static final String ROLE_SUPER_ADMIN = "SuperAdmin";

    private final CurrentUserService currentUserService;

    public RequestScope(CurrentUserService currentUserService) {
        this.currentUserService = currentUserService;
    }

    /**
     * Stops a user signed in to one district from reading or changing another district's records.
     * Super admins (and tokens without a district) may work in any district.
     */
    public void requireDistrict(Integer districtId) {
        if (districtId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "districtId is required");
        }
        Optional<JwtAuthenticationDetails> jwt = currentUserService.getCurrentJwtDetails();
        if (jwt.isEmpty()) {
            return;
        }
        JwtAuthenticationDetails d = jwt.get();
        if (ROLE_SUPER_ADMIN.equalsIgnoreCase(d.roleName()) || d.districtId() == null) {
            return;
        }
        if (!d.districtId().equals(districtId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not have access to this district");
        }
    }

    public Integer currentUserId() {
        return currentUserService.getCurrentUser().map(User::getUserId).orElse(null);
    }

    /** Name stored next to a change so people can see who made it. */
    public String currentUserName() {
        return currentUserService.getCurrentUser()
                .map(u -> {
                    String n = u.getDisplayName();
                    if (n == null || n.isBlank()) {
                        n = u.getEmail();
                    }
                    return n == null ? null : (n.length() > 150 ? n.substring(0, 150) : n);
                })
                .orElse(null);
    }
}
