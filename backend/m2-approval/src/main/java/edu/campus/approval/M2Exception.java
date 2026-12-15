package edu.campus.approval;

import java.util.List;
import static edu.campus.approval.M2Models.AvailabilityConflict;

public final class M2Exception extends RuntimeException {
    public final int status;
    public final String code;
    public final List<AvailabilityConflict> conflicts;
    public M2Exception(int status, String code, String message) { this(status,code,message,List.of()); }
    public M2Exception(int status, String code, String message,List<AvailabilityConflict> conflicts) {
        super(message); this.status=status; this.code=code; this.conflicts=List.copyOf(conflicts);
    }
    public static M2Exception input(String message) { return new M2Exception(400,"INVALID_INPUT",message); }
}
