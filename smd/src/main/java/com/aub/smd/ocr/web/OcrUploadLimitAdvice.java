package com.aub.smd.ocr.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.util.unit.DataSize;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import com.aub.smd.ocr.domain.OcrSource;

/**
 * A file over {@code spring.servlet.multipart.max-file-size} is refused while the request is parsed,
 * before any controller runs. Show the normal upload error instead of an error page.
 */
@ControllerAdvice
class OcrUploadLimitAdvice {

    private final DataSize maxFileSize;

    // Reads the setting, not OcrService: this advice is loaded in every MVC test slice.
    OcrUploadLimitAdvice(@Value("${smd.storage.max-file-size}") DataSize maxFileSize) {
        this.maxFileSize = maxFileSize;
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    String tooLarge(RedirectAttributes redirect) {
        return OcrController.rejected(redirect, "IMG_TOO_LARGE",
                "The file is larger than " + maxFileSize.toMegabytes() + " MB.",
                OcrSource.DEFAULT.value(), false);
    }
}
