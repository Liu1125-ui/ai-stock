package com.aistock.user.account;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.UUID;
/** Safe account projection; credentials and session tokens are intentionally absent. */
public record ProfileView(UUID userId,String email,String nickname,String role,String status,
        boolean emailVerified,boolean experimentAllowed,long revision,String avatarStyle,
        @JsonInclude(JsonInclude.Include.NON_NULL) String avatarImage) {
    public ProfileView(UUID userId,String email,String nickname,String role,String status,
                       boolean emailVerified,boolean experimentAllowed,long revision,String avatarStyle) {
        this(userId,email,nickname,role,status,emailVerified,experimentAllowed,revision,avatarStyle,null);
    }
    public ProfileView(UUID userId,String email,String nickname,String role,String status,
                       boolean emailVerified,boolean experimentAllowed,long revision) {
        this(userId,email,nickname,role,status,emailVerified,experimentAllowed,revision,null);
    }
}
