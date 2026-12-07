/**
 * <b>Shared</b>: cross-cutting building blocks (clock, later: common helpers).
 * Open module: every other module may use all of its classes. Keep it small: no business logic here.
 * <p>
 * Standard layout (CLAUDE.md §4): config/ (and web/ for shared page helpers, if ever needed).
 */
@ApplicationModule(displayName = "Shared", type = ApplicationModule.Type.OPEN)
package com.aub.smd.shared;

import org.springframework.modulith.ApplicationModule;
