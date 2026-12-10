package de.norm.events.common

import org.springframework.modulith.ApplicationModule

/**
 * Marks the `common` package as an OPEN Spring Modulith module, as the BFF and the importer mark
 * theirs: any module may use its shared helpers without declaring a dependency.
 */
@ApplicationModule(type = ApplicationModule.Type.OPEN)
class CommonModule
