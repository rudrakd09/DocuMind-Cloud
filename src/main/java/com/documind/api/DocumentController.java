package com.documind.api;

import com.documind.document.DocumentService;
import com.documind.document.DocumentService.IngestResult;
import com.documind.document.DocumentService.Outcome;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/documents")
public class DocumentController {

    public record UploadResponse(Outcome status, String message, DocumentDto document) {}

    private final DocumentService documents;

    public DocumentController(DocumentService documents) {
        this.documents = documents;
    }

    /** Uploads and indexes a PDF. {@code /upload} is kept for older clients. */
    @PostMapping(value = {"", "/upload"}, consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<UploadResponse> upload(@RequestParam("file") MultipartFile file) throws IOException {
        IngestResult result = documents.ingest(file.getOriginalFilename(), file.getBytes());
        DocumentDto doc = DocumentDto.from(result.document());

        return switch (result.outcome()) {
            case CREATED -> ResponseEntity.created(URI.create("/api/documents/" + doc.id()))
                    .body(new UploadResponse(Outcome.CREATED, "Indexed " + doc.name() + ".", doc));
            case REPLACED -> ResponseEntity.ok(
                    new UploadResponse(Outcome.REPLACED, "Replaced the earlier version of " + doc.name() + ".", doc));
            case UNCHANGED -> ResponseEntity.ok(
                    new UploadResponse(Outcome.UNCHANGED, doc.name() + " is already indexed and unchanged.", doc));
        };
    }

    @GetMapping
    public List<DocumentDto> list() {
        return documents.list().stream().map(DocumentDto::from).toList();
    }

    @GetMapping("/{id}")
    public DocumentDto get(@PathVariable UUID id) {
        return DocumentDto.from(documents.get(id));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        documents.delete(id);
    }

    /** {@code DELETE /api/documents?name=Lab8.pdf}, kept for older clients. */
    @DeleteMapping(params = "name")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteByName(@RequestParam String name) {
        documents.deleteByName(name);
    }
}
