/**
 * Public contract of the recordstore module: the only package other
 * modules may import. Contracts, ports and DTO records live here;
 * controllers, handlers and implementation stay in sibling packages
 * (http, application, domain, infrastructure) and are never imported
 * across modules.
 */
package com.example.spike.recordstore.api;
