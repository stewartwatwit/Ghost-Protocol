package com.ghostprotocol.backend.guardian;

import com.ghostprotocol.backend.auth.User;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Always the logged-in user's own data: the ID comes from the session, never from the client. */
@RestController
public class GuardianProfileController {

    private final GuardianProfileService guardianProfileService;

    public GuardianProfileController(GuardianProfileService guardianProfileService) {
        this.guardianProfileService = guardianProfileService;
    }

    @GetMapping("/api/guardian/profile")
    public GuardianProfileResponse profile(@AuthenticationPrincipal User user) {
        return guardianProfileService.getProfile(user.getId());
    }
}
