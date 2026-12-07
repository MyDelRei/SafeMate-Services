package com.aub.smd.ocr.web;

import java.io.IOException;
import java.time.Duration;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import com.aub.smd.ocr.domain.OcrSource;
import com.aub.smd.ocr.service.OcrService;
import com.aub.smd.ocr.service.OcrUploadRejectedException;

/**
 * ML → OCR page (CLAUDE.md §9). No business logic: validate input shape → call service → view.
 */
@Controller
@RequestMapping("/ml/ocr")
class OcrController {

    static final String VIEW = "ocr/index";

    private final OcrService service;

    OcrController(OcrService service) {
        this.service = service;
    }

    @GetMapping
    String index(Model model) {
        fill(model, null);
        return VIEW;
    }

    @GetMapping("/{id}")
    String show(@PathVariable long id, Model model) {
        OcrResultView view = service.result(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        fill(model, view);
        return VIEW;
    }

    /** Post/Redirect/Get: refreshing the result page never uploads again. */
    @PostMapping
    String upload(@RequestParam(name = "file", required = false) MultipartFile file,
                  @RequestParam(name = "source", defaultValue = "web") String source,
                  @RequestParam(name = "detail", defaultValue = "false") boolean detail,
                  RedirectAttributes redirect) {
        try {
            byte[] bytes = file == null ? new byte[0] : file.getBytes();
            String name = file == null ? null : file.getOriginalFilename();
            long id = service.upload(name, bytes, source, detail);
            return "redirect:/ml/ocr/" + id;
        } catch (OcrUploadRejectedException e) {
            return rejected(redirect, e.code(), e.getMessage(), source, detail);
        } catch (IOException e) {
            return rejected(redirect, "UPLOAD_ERROR", "The upload could not be read. Please try again.", source, detail);
        }
    }

    /** Stored SML JSON, pretty printed, without calling SML again. */
    @GetMapping(value = "/{id}/raw", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<String> raw(@PathVariable long id) {
        return service.rawJson(id)
                .map(json -> ResponseEntity.ok()
                        .contentType(new MediaType(MediaType.APPLICATION_JSON, java.nio.charset.StandardCharsets.UTF_8))
                        .header("X-Content-Type-Options", "nosniff")
                        .body(json))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @GetMapping("/{id}/image")
    ResponseEntity<byte[]> image(@PathVariable long id) {
        return service.image(id)
                .map(img -> ResponseEntity.ok()
                        .contentType(MediaType.parseMediaType(img.contentType()))
                        .header("X-Content-Type-Options", "nosniff")
                        .header("Content-Disposition", "inline")
                        .cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePrivate())
                        .body(img.bytes()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    static String rejected(RedirectAttributes redirect, String code, String message, String source, boolean detail) {
        redirect.addFlashAttribute("uploadErrorCode", code);
        redirect.addFlashAttribute("uploadError", message);
        redirect.addFlashAttribute("selectedSource", source);
        redirect.addFlashAttribute("detail", detail);
        return "redirect:/ml/ocr";
    }

    private void fill(Model model, OcrResultView view) {
        model.addAttribute("view", view);
        model.addAttribute("sources", OcrSource.allValues());
        if (!model.containsAttribute("selectedSource")) {
            model.addAttribute("selectedSource", view != null ? view.upload().getSource() : OcrSource.DEFAULT.value());
        }
        if (!model.containsAttribute("detail")) {
            model.addAttribute("detail", view != null && view.upload().isDetail());
        }
        model.addAttribute("maxUploadBytes", service.maxUploadSize().toBytes());
        model.addAttribute("maxUploadMb", service.maxUploadSize().toMegabytes());
    }
}
