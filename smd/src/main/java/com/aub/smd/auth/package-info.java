/**
 * <b>Back office auth</b>: login, roles, DB sessions (5 min idle), activity and security events.
 * <p>
 * Standard layout (CLAUDE.md §4): api/ (public to other modules) · web/ · service/ · domain/ · infra/ · config/.
 */
@ApplicationModule(displayName = "Back office auth", allowedDependencies = {  })
package com.aub.smd.auth;

import org.springframework.modulith.ApplicationModule;
