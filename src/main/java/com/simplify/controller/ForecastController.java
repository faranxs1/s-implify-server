package com.simplify.controller;

import com.simplify.dto.ApiResponse;
import com.simplify.dto.forecast.ForecastDtos.Overview;
import com.simplify.service.forecast.ForecastService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/forecast")
@Tag(name = "AI Forecast", description = "End-of-year STAAR projections, early warning and backtest accuracy")
public class ForecastController {

    private final ForecastService service;

    public ForecastController(ForecastService service) {
        this.service = service;
    }

    @Operation(summary = "Forecast for the district or one campus",
            description = "Learns from the previous school year (quarter scores, prior STAAR, attendance) and the STAAR results "
                    + "that followed, then projects this year's end-of-year levels as of the given quarter. "
                    + "Includes campus projections, an early-warning list and a backtest on last year.")
    @GetMapping("/overview")
    public ResponseEntity<ApiResponse<Overview>> overview(
            @RequestParam Integer districtId,
            @RequestParam Integer academicYearId,
            @RequestParam String quarterCode,
            @RequestParam(required = false) String campusCode) {
        return ResponseEntity.ok(ApiResponse.success(service.overview(districtId, academicYearId, quarterCode, campusCode)));
    }
}
