/**
 * <b>SML client</b>: the only code that calls the SML ML service (token login + OCR).
 * <p>
 * Standard layout (CLAUDE.md §4): api/ (public to other modules) · web/ · service/ · domain/ · infra/ · config/.
 */
@ApplicationModule(displayName = "SML client", allowedDependencies = { "rest :: api" })
package com.aub.smd.sml;

import org.springframework.modulith.ApplicationModule;
