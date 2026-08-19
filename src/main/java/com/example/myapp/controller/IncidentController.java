package com.example.myapp.controller;

import com.example.myapp.model.Incident;
import com.example.myapp.repository.IncidentRepository;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/incidents")
@CrossOrigin(origins = "*")
public class IncidentController {

    @Autowired
    private IncidentRepository incidentRepository;

    // =========================
    // CREATE INCIDENT
    // POST /api/incidents
    // =========================
    @PostMapping
    public ResponseEntity<?> createIncident(
            @RequestBody Map<String, Object> request) {

        try {

            String title = request.get("title") != null
                    ? request.get("title").toString().trim()
                    : "";

            String severity = request.get("severity") != null
                    ? request.get("severity").toString()
                    : "P2";

            String status = request.get("status") != null
                    ? request.get("status").toString()
                    : "Open";

            String assignee = request.get("assignee") != null
                    ? request.get("assignee").toString()
                    : "MK";

            if (title.isEmpty()) {
                return ResponseEntity.badRequest().body(
                        Map.of("error", "Incident title is required")
                );
            }

            // Generate incident ID
            long nextNumber = incidentRepository.count() + 1;
            String incidentId = String.format("INC-%03d", nextNumber);

            // Create Incident object
            Incident incident = new Incident(
                    incidentId,
                    title,
                    severity,
                    status,
                    assignee,
                    LocalDateTime.now()
            );

            // Save to database
            Incident savedIncident = incidentRepository.save(incident);

            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(savedIncident);

        } catch (Exception e) {

            e.printStackTrace();

            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(
                            Map.of(
                                    "error",
                                    "Failed to create incident",
                                    "message",
                                    e.getMessage() != null
                                            ? e.getMessage()
                                            : "Unknown error"
                            )
                    );
        }
    }

    // =========================
    // GET ALL INCIDENTS
    // GET /api/incidents
    // =========================
    @GetMapping
    public ResponseEntity<List<Incident>> getAllIncidents() {

        List<Incident> incidents =
                incidentRepository.findAllByOrderByCreatedAtDesc();

        return ResponseEntity.ok(incidents);
    }

    // =========================
    // GET ONE INCIDENT
    // GET /api/incidents/{id}
    // =========================
    @GetMapping("/{id}")
    public ResponseEntity<?> getIncident(@PathVariable Long id) {

        return incidentRepository.findById(id)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() ->
                        ResponseEntity.status(HttpStatus.NOT_FOUND)
                                .body(
                                        Map.of(
                                                "error",
                                                "Incident not found"
                                        )
                                )
                );
    }

    // =========================
    // DELETE INCIDENT
    // DELETE /api/incidents/{id}
    // =========================
    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteIncident(@PathVariable Long id) {

        if (!incidentRepository.existsById(id)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(
                            Map.of(
                                    "error",
                                    "Incident not found"
                            )
                    );
        }

        incidentRepository.deleteById(id);

        return ResponseEntity.ok(
                Map.of(
                        "message",
                        "Incident deleted successfully"
                )
        );
    }
}