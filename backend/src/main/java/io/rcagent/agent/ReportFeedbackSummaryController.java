package io.rcagent.agent;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/**
 * Cross-task feedback aggregate for operations leads: accuracy by service and recurring human
 * corrections. GET follows the repository-wide VIEWER rule; the projection is read-only.
 */
@RestController
@RequestMapping("/api/reports/feedback")
public class ReportFeedbackSummaryController {
    private final ReportFeedbackService feedback;

    public ReportFeedbackSummaryController(ReportFeedbackService feedback) {
        this.feedback = feedback;
    }

    @GetMapping("/summary")
    public ReportFeedbackService.FeedbackSummaryView summary(
            @RequestParam(required = false) Instant since,
            @RequestParam(required = false) Instant until,
            @RequestParam(required = false) String service) {
        return feedback.summary(since, until, service);
    }
}
