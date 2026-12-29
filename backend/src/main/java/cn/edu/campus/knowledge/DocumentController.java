package cn.edu.campus.knowledge;

import cn.edu.campus.security.Accounts.Identity;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static cn.edu.campus.knowledge.DocumentModels.*;
import static org.springframework.http.HttpStatus.NOT_FOUND;

@RestController
@RequestMapping("/api/v1")
public class DocumentController {
    private final KnowledgeService service;

    DocumentController(KnowledgeService service) {
        this.service = service;
    }

    @GetMapping("/documents")
    List<Version> list(@AuthenticationPrincipal Identity u) {
        return service.listDocuments(u);
    }

    @PostMapping("/documents")
    Version create(@AuthenticationPrincipal Identity u, @RequestBody Draft draft, HttpServletRequest req) {
        return service.createDocument(u, draft, trace(req));
    }

    @GetMapping("/documents/{docCode}/versions")
    List<Version> versions(@AuthenticationPrincipal Identity u, @PathVariable String docCode) {
        return service.listVersions(u, docCode);
    }

    @GetMapping("/documents/{docCode}/logs")
    List<LogEntry> logs(@AuthenticationPrincipal Identity u, @PathVariable String docCode) {
        return service.logs(u, docCode);
    }

    @GetMapping("/versions/{versionId}")
    Version get(@AuthenticationPrincipal Identity u, @PathVariable String versionId) {
        return service.getVersion(u, versionId);
    }

    @PutMapping("/versions/{versionId}")
    Version edit(@AuthenticationPrincipal Identity u, @PathVariable String versionId,
                 @RequestBody Edit edit, HttpServletRequest req) {
        return service.updateDraft(u, versionId, edit, trace(req));
    }

    @PostMapping("/versions/{versionId}/pending")
    Version pending(@AuthenticationPrincipal Identity u, @PathVariable String versionId,
                    @RequestBody Check check, HttpServletRequest req) {
        return service.markPending(u, versionId, check, trace(req));
    }

    @PostMapping("/versions/{versionId}/publish")
    Version publish(@AuthenticationPrincipal Identity u, @PathVariable String versionId,
                    @RequestBody Publish publish, HttpServletRequest req) {
        return service.publish(u, versionId, publish, trace(req));
    }

    @PostMapping("/versions/{versionId}/revise")
    Version revise(@AuthenticationPrincipal Identity u, @PathVariable String versionId,
                   @RequestBody Start start, HttpServletRequest req) {
        return service.revise(u, versionId, start, trace(req));
    }

    @PostMapping("/versions/{versionId}/disable")
    Version disable(@AuthenticationPrincipal Identity u, @PathVariable String versionId,
                    @RequestBody Check check, HttpServletRequest req) {
        return service.disable(u, versionId, check, trace(req));
    }

    @GetMapping(value = "/evidence/{code}", produces = MediaType.IMAGE_JPEG_VALUE)
    ClassPathResource image(@PathVariable String code) {
        return new ClassPathResource("evidence/" + switch (code) {
            case "DOC-13" -> "2026-2027学年校历.jpg";
            case "DOC-12" -> "主校区校园地图.jpg";
            default -> throw new ResponseStatusException(NOT_FOUND);
        });
    }

    private static String trace(HttpServletRequest req) {
        return String.valueOf(req.getAttribute("trace"));
    }
}
