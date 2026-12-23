/**
 * Synchronous external service definitions and operations: REST/DB/script/bean/expression executors, mapping and error handling, OpenAPI import and execution log, behind serviceregistry.api.
 *
 * <p>Not responsible for: Asynchronous event and channel pub/sub (eventregistry), SLA clocks (sla).
 *
 * <p>Tier: platform (index group: Tích hợp & kênh). Consumes engineshared, secrets, security, sla and web through their api packages.
 */
package com.example.spike.serviceregistry;
