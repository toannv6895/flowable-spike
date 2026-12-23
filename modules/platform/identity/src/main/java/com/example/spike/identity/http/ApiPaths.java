package com.example.spike.identity.http;

/** Identity REST paths. */
public final class ApiPaths {
    public static final String BASE = "/api/identity";
    public static final String ME = "/me";
    public static final String USERS = "/users";
    public static final String GROUPS = "/groups";
    /** Public: how the frontend should authenticate (mode/preset/URLs). */
    public static final String CONFIG = "/config";
    /** BFF login start: 302 to the IdP (Authorization Code + PKCE). */
    public static final String LOGIN = "/login";
    /** BFF login callback: code exchange, session cookie, 302 back. */
    public static final String CALLBACK = "/callback";
    /** Logout: POST returns the RP logout URL, GET redirects to it. */
    public static final String LOGOUT = "/logout";
    /** IdP server-to-server back-channel logout (logout_token form). */
    public static final String BACK_CHANNEL_LOGOUT =
            "/back-channel-logout";

    private ApiPaths() {
    }
}
