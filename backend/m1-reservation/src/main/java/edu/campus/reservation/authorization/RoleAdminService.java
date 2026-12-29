package edu.campus.reservation.authorization;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import edu.campus.reservation.application.M1ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RoleAdminService {
    private static final Pattern ROLE_CODE = Pattern.compile("^[A-Z][A-Z0-9_]{1,31}$");

    // New rooms have no prior scope. Only a global administrator may delegate
    // creation, including via a custom role containing the same permission.
    private static final String GLOBAL_ROLE_SQL = """
        r.role_code = 'M1_ADMIN' OR EXISTS (
            SELECT 1 FROM m1_role_permission rp
            WHERE rp.role_id = r.role_id AND rp.permission_code = 'm1:rooms:create'
        )
        """;

    public record RoleView(String code, String name, List<String> permissions) {}
    public record RoleCatalog(List<String> permissions, List<RoleView> roles) {}
    public record RoleInput(String code, String name, List<String> permissions) {}
    public record RoleAssignment(String username, List<String> roleCodes, List<String> roomScopes) {}
    public record RoleAssignmentInput(String username, List<String> roleCodes, List<String> roomScopes) {}

    private final JdbcTemplate db;

    public RoleAdminService(JdbcTemplate db) {
        this.db = db;
    }

    public RoleCatalog catalog() {
        List<String> permissions = db.queryForList(
            "SELECT permission_code FROM m1_permission ORDER BY permission_code", String.class);
        List<RoleView> roles = db.query("""
            SELECT role_code, name FROM m1_role WHERE active = true ORDER BY role_code
            """, (rs, row) -> role(rs.getString("role_code"), rs.getString("name")));
        return new RoleCatalog(permissions, roles);
    }

    @Transactional
    public RoleView createRole(RoleInput input) {
        if (input == null || input.code() == null || !ROLE_CODE.matcher(input.code()).matches()) {
            throw invalid("角色编码格式无效");
        }
        if (input.name() == null || input.name().isBlank() || input.name().trim().length() > 80) {
            throw invalid("角色名称必填且不能超过 80 个字符");
        }
        List<String> permissionCodes = input.permissions();
        if (permissionCodes == null || permissionCodes.stream().anyMatch(p -> p == null || p.isBlank())
            || permissionCodes.stream().distinct().count() != permissionCodes.size()) {
            throw invalid("权限列表无效或包含重复项");
        }
        Set<String> knownPermissions = Set.copyOf(db.queryForList(
            "SELECT permission_code FROM m1_permission", String.class));
        if (!knownPermissions.containsAll(permissionCodes)) throw invalid("角色只能使用 M1 固定权限目录中的权限");

        Long roleId = db.queryForObject("""
            INSERT INTO m1_role(role_code, name, is_system) VALUES (?, ?, false) RETURNING role_id
            """, Long.class, input.code(), input.name().trim());
        for (String permission : permissionCodes) {
            db.update("INSERT INTO m1_role_permission(role_id, permission_code) VALUES (?, ?)", roleId, permission);
        }
        return role(input.code(), input.name().trim());
    }

    public List<RoleAssignment> assignments(List<String> authorizedRoomScopes, boolean mayManageGlobally) {
        List<String> usernames;
        if (mayManageGlobally) {
            usernames = db.queryForList(
                "SELECT DISTINCT username_normalized FROM m1_user_role ORDER BY username_normalized", String.class);
        } else if (authorizedRoomScopes == null || authorizedRoomScopes.isEmpty()) {
            return List.of();
        } else {
            String scopeParameters = placeholders(authorizedRoomScopes.size());
            List<Object> parameters = new java.util.ArrayList<>(authorizedRoomScopes);
            usernames = db.queryForList("""
                SELECT s.username_normalized
                FROM m1_user_room_scope s
                GROUP BY s.username_normalized
                HAVING bool_and(s.room_code IN (%s))
                  AND NOT EXISTS (
                    SELECT 1 FROM m1_user_role ur JOIN m1_role r ON r.role_id = ur.role_id
                    WHERE ur.username_normalized = s.username_normalized AND (%s)
                  )
                ORDER BY s.username_normalized
                """.formatted(scopeParameters, GLOBAL_ROLE_SQL), String.class, parameters.toArray());
        }
        return usernames.stream().map(this::assignmentFor).toList();
    }

    @Transactional
    public RoleAssignment assign(RoleAssignmentInput input, String actorUsername, boolean mayAssignGlobalRole,
        List<String> authorizedRoomScopes) {
        if (input == null) throw invalid("角色分配内容无效");
        String username = normalizeUsername(input.username());
        List<String> roleCodes = input.roleCodes();
        List<String> roomScopes = input.roomScopes();
        if (roleCodes == null || roomScopes == null || hasInvalidEntries(roleCodes) || hasInvalidEntries(roomScopes)
            || roleCodes.stream().distinct().count() != roleCodes.size()
            || roomScopes.stream().distinct().count() != roomScopes.size()) {
            throw invalid("角色或房间范围列表无效");
        }
        if (!mayAssignGlobalRole && containsGlobalRole(roleCodes)) {
            throw new M1ApiException(403, "FORBIDDEN", "只有 M1 全局管理员可以委派全局管理或新建房间权限");
        }
        if (!mayAssignGlobalRole) {
            if (authorizedRoomScopes == null || authorizedRoomScopes.isEmpty()
                || !authorizedRoomScopes.containsAll(roomScopes)) {
                throw new M1ApiException(403, "FORBIDDEN", "只能管理自己负责房间范围内的角色分配");
            }
            List<String> currentScopes = db.queryForList(
                "SELECT room_code FROM m1_user_room_scope WHERE username_normalized = ?", String.class, username);
            List<String> currentRoles = db.queryForList("""
                SELECT r.role_code FROM m1_user_role ur JOIN m1_role r ON r.role_id = ur.role_id
                WHERE ur.username_normalized = ?
                """, String.class, username);
            if (currentScopes.isEmpty() || !authorizedRoomScopes.containsAll(currentScopes)
                || containsGlobalRole(currentRoles)) {
                throw new M1ApiException(403, "FORBIDDEN", "只能管理已有房间范围完全位于自己权限内的用户");
            }
        }
        List<String> knownRoles = roleCodes.isEmpty() ? List.of() : db.queryForList("""
            SELECT role_code FROM m1_role WHERE active = true AND role_code IN (%s)
            """.formatted(placeholders(roleCodes.size())), String.class, roleCodes.toArray());
        if (!Set.copyOf(knownRoles).containsAll(roleCodes)) throw notFound("角色不存在或已停用");
        if (!roomScopes.isEmpty()) {
            List<String> knownRooms = db.queryForList("""
                SELECT room_code FROM m1_room WHERE room_code IN (%s)
                """.formatted(placeholders(roomScopes.size())), String.class, roomScopes.toArray());
            if (!Set.copyOf(knownRooms).containsAll(roomScopes)) throw notFound("房间范围中包含不存在的房间");
        }

        String actor = normalizeUsername(actorUsername);
        db.update("DELETE FROM m1_user_role WHERE username_normalized = ?", username);
        db.update("DELETE FROM m1_user_room_scope WHERE username_normalized = ?", username);
        for (String roleCode : roleCodes) {
            db.update("""
                INSERT INTO m1_user_role(username_normalized, user_id, display_name, role_id, assigned_by_username)
                SELECT ?, NULL, NULL, role_id, ? FROM m1_role WHERE role_code = ?
                """, username, actor, roleCode);
        }
        for (String roomCode : roomScopes) {
            db.update("INSERT INTO m1_user_room_scope(username_normalized, room_code) VALUES (?, ?)", username, roomCode);
        }
        return new RoleAssignment(username, List.copyOf(roleCodes), List.copyOf(roomScopes));
    }

    private RoleView role(String code, String name) {
        List<String> permissions = db.queryForList("""
            SELECT permission_code FROM m1_role_permission WHERE role_id =
              (SELECT role_id FROM m1_role WHERE role_code = ?) ORDER BY permission_code
            """, String.class, code);
        return new RoleView(code, name, permissions);
    }

    private RoleAssignment assignmentFor(String username) {
        List<String> roles = db.queryForList("""
            SELECT r.role_code FROM m1_user_role ur JOIN m1_role r ON r.role_id = ur.role_id
            WHERE ur.username_normalized = ? ORDER BY r.role_code
            """, String.class, username);
        List<String> scopes = db.queryForList("""
            SELECT room_code FROM m1_user_room_scope WHERE username_normalized = ? ORDER BY room_code
            """, String.class, username);
        return new RoleAssignment(username, roles, scopes);
    }

    private boolean hasInvalidEntries(List<String> values) {
        return values.stream().anyMatch(value -> value == null || value.isBlank() || value.length() > 64);
    }

    private String normalizeUsername(String username) {
        if (username == null || username.isBlank() || username.trim().length() > 64) {
            throw invalid("用户名必填且不能超过 64 个字符");
        }
        return username.trim().toLowerCase(Locale.ROOT);
    }

    private boolean containsGlobalRole(List<String> codes) {
        if (codes.isEmpty()) return false;
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM m1_role r WHERE r.role_code IN (%s) AND (%s))
            """.formatted(placeholders(codes.size()), GLOBAL_ROLE_SQL), Boolean.class, codes.toArray()));
    }

    private String placeholders(int count) {
        return String.join(",", java.util.Collections.nCopies(count, "?"));
    }

    private M1ApiException invalid(String message) {
        return new M1ApiException(400, "INVALID_INPUT", message);
    }

    private M1ApiException notFound(String message) {
        return new M1ApiException(404, "NOT_FOUND", message);
    }
}
