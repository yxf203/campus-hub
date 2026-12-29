package edu.campus.reservation.authorization;

import edu.campus.reservation.application.CurrentIdentity;
import edu.campus.reservation.application.M1ApiException;
import edu.campus.reservation.application.M1UserAccessService;
import org.springframework.stereotype.Service;

@Service
public class M1AuthorizationService {
    private static final String GLOBAL_ROLE = "M1_ADMIN";

    private final M1UserAccessService users;

    public M1AuthorizationService(M1UserAccessService users) {
        this.users = users;
    }

    public M1UserAccessService.UserAccess requireAnyPermission(CurrentIdentity identity, String... permissions) {
        M1UserAccessService.UserAccess access = users.findFor(identity.username());
        for (String permission : permissions) {
            if (access.permissions().contains(permission)) return access;
        }
        throw forbidden();
    }

    public M1UserAccessService.UserAccess requirePermission(CurrentIdentity identity, String permission) {
        return requireAnyPermission(identity, permission);
    }

    public void requireGlobalPermission(CurrentIdentity identity, String permission) {
        M1UserAccessService.UserAccess access = requirePermission(identity, permission);
        if (!access.roles().contains(GLOBAL_ROLE)) throw forbidden();
    }

    public void requireRoomCreation(CurrentIdentity identity, boolean hasInitialSeats) {
        var access = requireAnyPermission(identity, "m1:rooms:create", "m1:rooms:manage");
        if (access.roles().contains(GLOBAL_ROLE) && access.permissions().contains("m1:rooms:manage")) return;
        if (!access.permissions().contains("m1:rooms:create")) throw forbidden();
        // Legacy creation without a building and seats remains exclusive to global admins.
        if (!hasInitialSeats) throw new M1ApiException(400, "INVALID_INPUT", "请选择楼宇并填写座位数量");
    }

    public void requireRoomPermission(CurrentIdentity identity, String permission, String roomCode) {
        M1UserAccessService.UserAccess access = requirePermission(identity, permission);
        if (!access.roles().contains(GLOBAL_ROLE) && !access.roomScopes().contains(roomCode)) throw forbidden();
    }

    private M1ApiException forbidden() {
        return new M1ApiException(403, "FORBIDDEN", "你没有管理此 M1 资源的权限");
    }
}
