/**
 * <b>ML · OCR</b>: upload an image, store it, run SML OCR, show the result.
 * <p>
 * Standard layout (CLAUDE.md §4): api/ (public to other modules) · web/ · service/ · domain/ · infra/ · config/.
 */
@ApplicationModule(displayName = "ML · OCR", allowedDependencies = { "storage :: api", "sml :: api" })
package com.aub.smd.ocr;

import org.springframework.modulith.ApplicationModule;
