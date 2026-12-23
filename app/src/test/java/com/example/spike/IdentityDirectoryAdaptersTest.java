package com.example.spike;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import com.example.spike.identity.directory.CognitoDirectoryProvider;
import com.example.spike.identity.directory.DirectoryHttp;
import com.example.spike.identity.directory.DirectoryModel.DirectoryGroup;
import com.example.spike.identity.directory.DirectoryModel.DirectorySnapshot;
import com.example.spike.identity.directory.DirectoryModel.DirectoryUser;
import com.example.spike.identity.directory.DirectoryProperties;
import com.example.spike.identity.directory.KeycloakDirectoryProvider;
import com.example.spike.identity.directory.OktaDirectoryProvider;
import com.example.spike.web.api.HttpTransport;
import com.example.spike.secrets.api.SecretResolver;
import com.example.spike.serviceregistry.infrastructure.SecretResolverImpl;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AttributeType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.GroupType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ListGroupsRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ListGroupsResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ListUsersInGroupRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ListUsersInGroupResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ListUsersRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.ListUsersResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserStatusType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserType;

/** Fake HTTP seams: Keycloak Admin REST, Okta SSWS, Cognito SDK mock. */
class IdentityDirectoryAdaptersTest {

    private SecretResolver secrets() {
        Environment env = mock(Environment.class);
        when(env.getProperty(anyString())).thenReturn("test-secret");
        return new SecretResolverImpl(env);
    }

    // ---- Keycloak -------------------------------------------------------

    /**
     * Routes map a URL substring to the full JSON-array elements for that
     * endpoint; first/max query params slice the page like Keycloak does.
     */
    private HttpTransport keycloakTransport(Map<String, List<String>> routes,
                                            List<String> tokenBodies,
                                            List<String> authorizations) {
        List<String> keys = routes.keySet().stream()
                .sorted(Comparator.comparingInt(String::length).reversed()).toList();
        return (method, url, headers, body) -> {
            if (url.contains("/protocol/openid-connect/token")) {
                tokenBodies.add(body);
                return new HttpTransport.Response(200,
                        "{\"access_token\":\"kc-tok\",\"expires_in\":300}");
            }
            authorizations.add(headers.get("Authorization"));
            for (String key : keys) {
                if (url.contains(key)) {
                    List<String> elements = routes.get(key);
                    int first = queryInt(url, "first", 0);
                    int max = queryInt(url, "max", elements.size());
                    List<String> page = elements.subList(
                            Math.min(first, elements.size()),
                            Math.min(first + max, elements.size()));
                    return new HttpTransport.Response(200, "[" + String.join(",", page) + "]");
                }
            }
            return new HttpTransport.Response(404, "{}");
        };
    }

    private int queryInt(String url, String name, int fallback) {
        for (String pair : url.substring(url.indexOf('?') + 1).split("&")) {
            String[] kv = pair.split("=", 2);
            if (kv[0].equals(name)) {
                return Integer.parseInt(kv[1]);
            }
        }
        return fallback;
    }

    private Map<String, List<String>> keycloakRoutes() {
        String an = "{\"id\":\"u1\",\"username\":\"an\",\"firstName\":\"An\",\"lastName\":\"Nguyen\","
                + "\"email\":\"an@corp\",\"enabled\":true,"
                + "\"attributes\":{\"department\":[\"IT\"],\"title\":[\"Dev\"]}}";
        String boss = "{\"id\":\"u2\",\"username\":\"boss\",\"enabled\":true}";
        String gone = "{\"id\":\"u3\",\"username\":\"gone\",\"enabled\":false}";
        return Map.ofEntries(
                Map.entry("/users/u1/groups", List.of(
                        "{\"id\":\"g1\",\"name\":\"approvers\",\"path\":\"/approvers\"}",
                        "{\"id\":\"g2\",\"name\":\"it-team\",\"path\":\"/approvers/it-team\"}")),
                Map.entry("/users/u2/groups", List.of(
                        "{\"id\":\"g2\",\"name\":\"it-team\",\"path\":\"/approvers/it-team\"}")),
                Map.entry("/users/u3/groups", List.of()),
                Map.entry("/groups/g1/members", List.of(an)),
                Map.entry("/groups/g2/members", List.of(an, boss)),
                Map.entry("/roles/approver-role/users", List.of(an)),
                Map.entry("/roles/viewer/users", List.of(boss, gone)),
                Map.entry("/roles/default-roles-corp/users", List.of(an, boss, gone)),
                Map.entry("/roles/offline_access/users", List.of(an)),
                Map.entry("/roles/uma_authorization/users", List.of(an)),
                Map.entry("/users", List.of(an, boss, gone)),
                Map.entry("/groups", List.of("{\"id\":\"g1\",\"name\":\"approvers\",\"path\":\"/approvers\","
                        + "\"subGroups\":[{\"id\":\"g2\",\"name\":\"it-team\","
                        + "\"path\":\"/approvers/it-team\",\"subGroups\":[]}]}")),
                Map.entry("/roles", List.of(
                        "{\"id\":\"r1\",\"name\":\"approver-role\"}",
                        "{\"id\":\"r2\",\"name\":\"viewer\"}",
                        "{\"id\":\"r3\",\"name\":\"default-roles-corp\"}",
                        "{\"id\":\"r4\",\"name\":\"offline_access\"}",
                        "{\"id\":\"r5\",\"name\":\"uma_authorization\"}")));
    }

    @Test
    void keycloakClientCredentialsPagingGroupsAndRoles() {
        DirectoryProperties props = new DirectoryProperties();
        props.getKeycloak().setBaseUrl("https://kc.example:8443/");
        props.getKeycloak().setRealm("corp");
        props.getKeycloak().setClientId("directory-reader");
        props.getKeycloak().setClientSecretRef("secret://keycloak");
        props.getKeycloak().setPageSize(2);
        List<String> tokenBodies = new ArrayList<>();
        List<String> authorizations = new ArrayList<>();
        HttpTransport transport = keycloakTransport(keycloakRoutes(), tokenBodies, authorizations);
        KeycloakDirectoryProvider provider = new KeycloakDirectoryProvider(props,
                new DirectoryHttp(transport, secrets(),
                        IdentityStubEgress.guard("kc.example")),
                transport);

        assertEquals(DirectoryProperties.TYPE_KEYCLOAK, provider.source());
        DirectorySnapshot snapshot = provider.snapshot("default", null, true);
        assertTrue(tokenBodies.get(0).contains("grant_type=client_credentials"));
        assertTrue(authorizations.stream().allMatch("Bearer kc-tok"::equals));

        assertEquals(3, snapshot.users().size());
        DirectoryUser an = snapshot.users().get(0);
        assertEquals("an", an.id());
        assertEquals("u1", an.externalId());
        assertEquals("An Nguyen", an.displayName());
        assertEquals("an@corp", an.email());
        assertEquals("IT", an.department());
        assertEquals("Dev", an.jobTitle());
        assertTrue(an.active());
        assertEquals(List.of("approvers", "it-team"), an.groups());
        assertEquals(List.of("approver-role"), an.roles());
        assertFalse(snapshot.users().get(2).active());
        assertEquals(List.of("viewer"), snapshot.users().get(1).roles());

        assertEquals(2, snapshot.groups().size());
        DirectoryGroup itTeam = snapshot.groups().stream()
                .filter(g -> g.id().equals("it-team")).findFirst().orElseThrow();
        assertEquals(List.of("an", "boss"), itTeam.memberIds());

        // Built-in roles filtered; only realm roles remain.
        assertEquals(List.of("approver-role", "viewer"),
                snapshot.roles().stream().map(r -> r.id()).toList());
        assertEquals(List.of("boss", "gone"), snapshot.roles().get(1).memberIds());
        assertTrue(snapshot.complete());
    }

    @Test
    void keycloakPasswordGrantFallback() {
        DirectoryProperties props = new DirectoryProperties();
        props.getKeycloak().setBaseUrl("https://kc.example:8443");
        props.getKeycloak().setRealm("corp");
        props.getKeycloak().setUsername("admin");
        props.getKeycloak().setPasswordRef("secret://keycloak-admin");
        List<String> tokenBodies = new ArrayList<>();
        HttpTransport transport = keycloakTransport(
                Map.of("/users", List.of(), "/roles", List.of()),
                tokenBodies, new ArrayList<>());
        KeycloakDirectoryProvider provider = new KeycloakDirectoryProvider(props,
                new DirectoryHttp(transport, secrets(),
                        IdentityStubEgress.guard("kc.example")),
                transport);

        assertEquals(List.of(), provider.listUsers("default"));
        String form = tokenBodies.get(0);
        assertTrue(form.contains("grant_type=password"));
        assertTrue(form.contains("client_id=admin-cli"));
        assertTrue(form.contains("username=admin"));
        assertTrue(form.contains("password=test-secret"));
    }

    // ---- Okta -----------------------------------------------------------

    @Test
    void oktaSswsLinkPagingGroupsAndStatus() {
        DirectoryProperties props = new DirectoryProperties();
        props.getOkta().setBaseUrl("https://corp.okta.com/");
        props.getOkta().setApiTokenRef("secret://okta");
        props.getOkta().setPageSize(1);
        List<String> authorizations = new ArrayList<>();
        String an = "{\"id\":\"ok1\",\"status\":\"ACTIVE\",\"profile\":{\"login\":\"an@corp\","
                + "\"firstName\":\"An\",\"lastName\":\"Nguyen\",\"email\":\"an@corp\","
                + "\"department\":\"IT\",\"title\":\"Dev\"}}";
        String boss = "{\"id\":\"ok2\",\"status\":\"SUSPENDED\",\"profile\":"
                + "{\"login\":\"boss@corp\",\"displayName\":\"Boss\"}}";
        HttpTransport transport = (method, url, headers, body) -> {
            authorizations.add(headers.get("Authorization"));
            if (url.contains("/api/v1/groups/g1/users")) {
                return new HttpTransport.Response(200,
                        url.contains("after=ok1") ? "[]" : "[" + an + "]");
            }
            if (url.contains("/api/v1/groups")) {
                if (url.contains("after=g1")) {
                    return new HttpTransport.Response(200, "[]");
                }
                if (url.contains("after=g0")) {
                    return new HttpTransport.Response(200,
                            "[{\"id\":\"g1\",\"type\":\"OKTA_GROUP\",\"profile\":"
                                    + "{\"name\":\"approvers\"}}]");
                }
                return new HttpTransport.Response(200,
                        "[{\"id\":\"g0\",\"type\":\"BUILT_IN\",\"profile\":"
                                + "{\"name\":\"Everyone\"}}]");
            }
            if (url.contains("/api/v1/users")) {
                if (url.contains("after=ok2")) {
                    return new HttpTransport.Response(200, "[]");
                }
                if (url.contains("after=ok1")) {
                    return new HttpTransport.Response(200, "[" + boss + "]");
                }
                return new HttpTransport.Response(200, "[" + an + "]",
                        Map.of("Link", "<https://corp.okta.com/api/v1/users?limit=1&after=ok1>"
                                + "; rel=\"next\""));
            }
            return new HttpTransport.Response(404, "{}");
        };
        OktaDirectoryProvider provider = new OktaDirectoryProvider(props, transport, secrets(),
                IdentityStubEgress.guard("corp.okta.com"));

        assertEquals(DirectoryProperties.TYPE_OKTA, provider.source());
        DirectorySnapshot snapshot = provider.snapshot("default", null, true);
        assertTrue(authorizations.stream().allMatch("SSWS test-secret"::equals));

        assertEquals(2, snapshot.users().size());
        DirectoryUser anUser = snapshot.users().get(0);
        assertEquals("an@corp", anUser.id());
        assertEquals("ok1", anUser.externalId());
        assertEquals("An Nguyen", anUser.displayName());
        assertEquals("IT", anUser.department());
        assertEquals("Dev", anUser.jobTitle());
        assertTrue(anUser.active());
        assertEquals(List.of("approvers"), anUser.groups());
        assertFalse(snapshot.users().get(1).active());

        // Everyone dropped; Okta groups double as roles, so roles stay empty.
        assertEquals(1, snapshot.groups().size());
        assertEquals(List.of("an@corp"), snapshot.groups().get(0).memberIds());
        assertEquals(List.of(), snapshot.roles());
        assertTrue(snapshot.complete());
    }

    // ---- Cognito ----------------------------------------------------------

    private UserType cognitoUser(String username, boolean enabled, UserStatusType status,
                                 Map<String, String> attributes) {
        return UserType.builder()
                .username(username)
                .enabled(enabled)
                .userStatus(status)
                .attributes(attributes.entrySet().stream()
                        .map(e -> AttributeType.builder().name(e.getKey()).value(e.getValue()).build())
                        .toList())
                .build();
    }

    @Test
    void cognitoPagingAttributesGroupsAndActive() {
        DirectoryProperties props = new DirectoryProperties();
        props.getCognito().setRegion("ap-southeast-1");
        props.getCognito().setUserPoolId("ap-southeast-1_pool");
        UserType an = cognitoUser("an", true, UserStatusType.CONFIRMED, Map.of(
                "sub", "sub-an", "email", "an@corp", "name", "An Nguyen",
                "custom:department", "IT", "custom:title", "Dev"));
        UserType boss = cognitoUser("boss", false, UserStatusType.CONFIRMED,
                Map.of("sub", "sub-boss"));
        UserType gone = cognitoUser("gone", true, UserStatusType.ARCHIVED,
                Map.of("sub", "sub-gone"));
        CognitoIdentityProviderClient client = mock(CognitoIdentityProviderClient.class);
        when(client.listUsers(any(ListUsersRequest.class))).thenAnswer(invocation -> {
            ListUsersRequest request = invocation.getArgument(0);
            assertEquals("ap-southeast-1_pool", request.userPoolId());
            return request.paginationToken() == null
                    ? ListUsersResponse.builder().users(an).paginationToken("p2").build()
                    : ListUsersResponse.builder().users(boss, gone).build();
        });
        when(client.listGroups(any(ListGroupsRequest.class))).thenReturn(
                ListGroupsResponse.builder().groups(
                        GroupType.builder().groupName("approvers").build(),
                        GroupType.builder().groupName("viewers").build()).build());
        AtomicReference<String> memberGroup = new AtomicReference<>();
        when(client.listUsersInGroup(any(ListUsersInGroupRequest.class))).thenAnswer(invocation -> {
            ListUsersInGroupRequest request = invocation.getArgument(0);
            memberGroup.set(request.groupName());
            if ("approvers".equals(request.groupName()) && request.nextToken() == null) {
                return ListUsersInGroupResponse.builder().users(an).nextToken("n2").build();
            }
            if ("approvers".equals(request.groupName())) {
                return ListUsersInGroupResponse.builder().users(boss).build();
            }
            return ListUsersInGroupResponse.builder().users(gone).build();
        });
        CognitoDirectoryProvider provider =
                new CognitoDirectoryProvider(props, secrets(), () -> client);

        assertEquals(DirectoryProperties.TYPE_COGNITO, provider.source());
        DirectorySnapshot snapshot = provider.snapshot("default", null, true);
        assertEquals(3, snapshot.users().size());
        DirectoryUser anUser = snapshot.users().get(0);
        assertEquals("an", anUser.id());
        assertEquals("sub-an", anUser.externalId());
        assertEquals("An Nguyen", anUser.displayName());
        assertEquals("an@corp", anUser.email());
        assertEquals("IT", anUser.department());
        assertEquals("Dev", anUser.jobTitle());
        assertTrue(anUser.active());
        assertEquals(List.of("approvers"), anUser.groups());
        assertFalse(snapshot.users().get(1).active()); // disabled
        assertFalse(snapshot.users().get(2).active()); // ARCHIVED

        assertEquals(2, snapshot.groups().size());
        assertEquals(List.of("an", "boss"), snapshot.groups().get(0).memberIds());
        assertEquals(List.of("gone"), snapshot.groups().get(1).memberIds());
        assertEquals(List.of(), snapshot.roles());
        assertTrue(snapshot.complete());
    }
}
