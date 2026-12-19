/**
 * Notifications to passengers: in-app messages, plus a SIMULATED email (written to email_log, never
 * sent). Listens to booking and payment events inside the transaction that raised them, so a
 * notification exists exactly when the change it describes was committed.
 */
package com.berthline.notification;
