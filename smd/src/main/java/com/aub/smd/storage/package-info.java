/**
 * <b>Storage</b>: saves uploaded images to disk and validates them (magic bytes, size).
 * <p>
 * Standard layout (CLAUDE.md §4): api/ (public to other modules) · web/ · service/ · domain/ · infra/ · config/.
 */
@ApplicationModule(displayName = "Storage", allowedDependencies = {  })
package com.aub.smd.storage;

import org.springframework.modulith.ApplicationModule;
