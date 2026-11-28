package com.scamintervention.platform.features.review;

import com.scamintervention.platform.features.review.dto.ReviewResponses.*;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("api")
@RequestMapping("/v1/review")
@PreAuthorize("hasAnyRole('REVIEWER', 'ADMIN')")
class ReviewController {
    private final ReviewQueryService queries;
    ReviewController(ReviewQueryService queries) { this.queries=queries; }

    @GetMapping("/transfers")
    ResponseEntity<Page> list(@RequestParam(required=false) String status, @RequestParam(required=false) String risk,
            @RequestParam(required=false) String from, @RequestParam(required=false) String to,
            @RequestParam(required=false) String cursor, @RequestParam(required=false) String limit) {
        return response(queries.list(ReviewFilter.parse(status,risk,from,to),cursor,limit));
    }
    @GetMapping("/transfers/{id}")
    ResponseEntity<Detail> detail(@PathVariable String id) { return response(queries.detail(id)); }

    @GetMapping("/stats")
    ResponseEntity<Stats> stats(@RequestParam(required=false) String status, @RequestParam(required=false) String risk,
            @RequestParam(required=false) String from, @RequestParam(required=false) String to) {
        return response(queries.stats(ReviewFilter.parse(status,risk,from,to)));
    }
    private static <T> ResponseEntity<T> response(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
