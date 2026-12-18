package app.splitmint.expenses;

import app.splitmint.common.ApiException;
import app.splitmint.security.CurrentUser;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/imports/splitwise")
public class ImportController {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ImportService imports;

    public ImportController(ImportService imports) { this.imports = imports; }

    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImportService.Preview preview(@RequestParam UUID groupId, @RequestParam("file") MultipartFile file) throws IOException {
        return imports.preview(CurrentUser.id(), groupId, read(file));
    }

    /** mapping is a JSON object from each name in the file to a member's user id. */
    @PostMapping(value = "/commit", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImportService.Result commit(@RequestParam UUID groupId, @RequestParam("file") MultipartFile file,
                                       @RequestParam("mapping") String mapping) throws IOException {
        if (mapping.length() > 20_000) throw ApiException.badRequest("invalid_mapping", "The name matching is too long");
        Map<String, UUID> m = new LinkedHashMap<>();
        try {
            Map<?, ?> raw = JSON.readValue(mapping, Map.class);
            for (var e : raw.entrySet()) {
                if (!(e.getKey() instanceof String k) || !(e.getValue() instanceof String v)) throw new IllegalArgumentException();
                m.put(k, UUID.fromString(v));
            }
        } catch (RuntimeException e) {
            throw ApiException.badRequest("invalid_mapping", "The name matching couldn't be read");
        }
        return imports.commit(CurrentUser.id(), groupId, read(file), m);
    }

    private static byte[] read(MultipartFile file) throws IOException {
        if (file.getSize() > SplitwiseCsv.MAX_BYTES) throw ApiException.badRequest("import_invalid", "The file is larger than 1 MB. Export one group at a time.");
        return file.getBytes();
    }
}
