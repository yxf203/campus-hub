package edu.campus.approval;

import edu.campus.identity.controller.ApiSupport;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.security.Principal;
import java.time.OffsetDateTime;
import java.time.LocalDate;
import java.util.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import static edu.campus.approval.M2Models.*;

@RestController
@RequestMapping("/api/v1/m2")
public class M2Controller {
    private final M2Access access; private final ClassroomService classrooms; private final ApplicationService applications;
    public M2Controller(M2Access access,ClassroomService classrooms,ApplicationService applications) { this.access=access; this.classrooms=classrooms; this.applications=applications; }
    @GetMapping("/access") public Map<String,List<String>> access(Principal principal) { return Map.of("permissions",access.permissions(access.current(principal).id())); }
    @GetMapping("/classrooms") public ClassroomPage classrooms(Principal principal,
        @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) OffsetDateTime startsAt,
        @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) OffsetDateTime endsAt,
        @RequestParam(defaultValue="") String keyword,@RequestParam(defaultValue="") String roomCode,
        @RequestParam(required=false) Integer expectedAttendees,@RequestParam(defaultValue="false") boolean onlyAvailable,
        @RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int pageSize) {
        return classrooms.search(access.require(principal,"m2:classroom:read"),startsAt,endsAt,keyword,roomCode,expectedAttendees,onlyAvailable,page,pageSize);
    }
    @GetMapping("/classrooms/hourly") public HourlyClassroomPage classroomsHourly(Principal principal,
        @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate date,@RequestParam String buildingCode,
        @RequestParam(defaultValue="") String roomCode,@RequestParam(defaultValue="") String keyword,
        @RequestParam(required=false) Integer expectedAttendees,
        @RequestParam(defaultValue="false") boolean onlyAvailable,@RequestParam(defaultValue="1") int page,
        @RequestParam(defaultValue="20") int pageSize) {
        return classrooms.searchHourly(access.require(principal,"m2:classroom:read"),date,buildingCode,roomCode,keyword,expectedAttendees,onlyAvailable,page,pageSize);
    }
    @PostMapping("/applications") public ResponseEntity<Application> submit(Principal principal,
        @RequestHeader("Idempotency-Key") String requestKey,@RequestBody ApplicationInput input,HttpServletRequest request) {
        var user=access.require(principal,"m2:application:create");
        access.require(principal,"m2:application:self:read");
        var result=applications.submit(user,M2Validation.key(requestKey),input,UUID.fromString(ApiSupport.requestId(request)));
        return ResponseEntity.status(result.created()?201:200).location(URI.create("/api/v1/m2/applications/"+result.application().applicationId()))
            .cacheControl(org.springframework.http.CacheControl.noStore()).body(result.application());
    }
    @GetMapping("/applications/by-request/{requestKey}") public Application byRequest(Principal principal,@PathVariable String requestKey) {
        return applications.byRequest(access.require(principal,"m2:application:self:read").id(),M2Validation.key(requestKey));
    }
    @GetMapping("/applications/{id}") public Application own(Principal principal,@PathVariable UUID id) {
        return applications.own(access.require(principal,"m2:application:self:read").id(),id);
    }
}
