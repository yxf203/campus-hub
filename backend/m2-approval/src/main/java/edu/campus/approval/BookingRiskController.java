package edu.campus.approval;

import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class BookingRiskController {
    private final BookingRiskService service;
    public BookingRiskController(BookingRiskService service) { this.service=service; }

    @GetMapping(BookingRiskSecurity.PATH)
    public ResponseEntity<BookingRiskService.Result> lookup(@RequestParam List<String> roomCodes,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) OffsetDateTime startsAt,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) OffsetDateTime endsAt) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.lookup(roomCodes,startsAt,endsAt));
    }
}
