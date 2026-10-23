package edu.campus.reservation.controller;

import edu.campus.reservation.occupancy.ExternalOccupancyService;
import edu.campus.reservation.occupancy.ExternalOccupancyService.OccupancyUpdate;
import edu.campus.reservation.occupancy.ExternalOccupancyService.OccupancyView;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/m1/internal/occupancy-blocks")
public class InternalOccupancyController {
    private final ExternalOccupancyService occupancy;

    public InternalOccupancyController(ExternalOccupancyService occupancy) {
        this.occupancy = occupancy;
    }

    @PutMapping("/{source}/{sourceId}")
    public OccupancyView update(@PathVariable String source, @PathVariable String sourceId,
        @RequestBody OccupancyUpdate input) {
        return occupancy.update(source, sourceId, input);
    }
}
