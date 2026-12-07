/**
 * <b>REST</b>: every outbound HTTP call (RestConnector, RestRequest, RestResponse, RestAuth).
 * <p>
 * Standard layout (CLAUDE.md §4): api/ (public to other modules) · web/ · service/ · domain/ · infra/ · config/.
 */
@ApplicationModule(displayName = "REST", allowedDependencies = {  })
package com.aub.smd.rest;

import org.springframework.modulith.ApplicationModule;
