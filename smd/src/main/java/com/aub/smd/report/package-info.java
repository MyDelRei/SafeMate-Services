/**
 * <b>Global Report</b>: report catalog (rpt_*), report functions, server-side filters, sort and paging.
 * <p>
 * Standard layout (CLAUDE.md §4): api/ (public to other modules) · web/ · service/ · domain/ · infra/ · config/.
 */
@ApplicationModule(displayName = "Global Report", allowedDependencies = {  })
package com.aub.smd.report;

import org.springframework.modulith.ApplicationModule;
