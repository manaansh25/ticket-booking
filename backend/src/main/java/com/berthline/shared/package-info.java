/**
 * Cross-cutting building blocks (errors, request tracing, security wiring, time).
 * Declared OPEN so every module may use its sub-packages. It must never depend
 * on a business module.
 */
@org.springframework.modulith.ApplicationModule(type = org.springframework.modulith.ApplicationModule.Type.OPEN)
package com.berthline.shared;
