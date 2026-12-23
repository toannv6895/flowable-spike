/**
 * Notification definitions and templates, email queue and delivery, approval links and lifecycle automation triggers, behind notification.api.
 *
 * <p>Not responsible for: Pub/sub events and channels (eventregistry), comments (comments), SLA clocks (sla, which only calls delivery).
 *
 * <p>Tier: platform (index group: Tích hợp & kênh). Consumes assignment, content, engineshared, identity, org, secrets, security and web through their api packages.
 */
package com.example.spike.notification;
