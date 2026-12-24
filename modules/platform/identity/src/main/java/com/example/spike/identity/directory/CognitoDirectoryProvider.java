package com.example.spike.identity.directory;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.example.spike.identity.directory.DirectoryModel.DirectoryGroup;
import com.example.spike.identity.directory.DirectoryModel.DirectorySnapshot;
import com.example.spike.identity.directory.DirectoryModel.DirectoryUser;
import com.example.spike.secrets.api.SecretContext;
import com.example.spike.secrets.api.SecretResolver;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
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

/**
 * Amazon Cognito user-pool directory read via the AWS SDK for Java v2
 * (ListUsers / ListGroups / ListUsersInGroup, token paging; IAM needs
 * cognito-idp:ListUsers, ListGroups, ListUsersInGroup on the pool).
 * Credentials: access-key-ref/secret-key-ref as secret:// references, or
 * the SDK default chain (IAM role / environment / profile) when both are
 * blank. Endpoint override supports LocalStack. The HTTP client is
 * url-connection-client, matching the SQS/SNS adapters. User id is the
 * Cognito username, externalId the immutable sub attribute; a user is
 * active when enabled and not ARCHIVED. Cognito groups carry an optional
 * IAM roleArn but no separate role list is exposed here, so snapshot
 * roles are empty. Read-only.
 */
@Component
public class CognitoDirectoryProvider implements IdentityDirectoryProvider {
    private final DirectoryProperties properties;
    private final SecretResolver secrets;
    private final Supplier<CognitoIdentityProviderClient> clientFactory;
    /** Non-null = tenant-authored config, tenant-bound secrets. */
    private final String tenantId;
    private volatile CognitoIdentityProviderClient client;
    private volatile String lastWatermark;

    @Autowired
    public CognitoDirectoryProvider(DirectoryProperties properties, SecretResolver secrets) {
        this(properties, secrets, (Supplier<CognitoIdentityProviderClient>) null);
    }

    /**
     * Test seam: factory supplies a fake/mock client instead of building
     * one from configuration. Public (not package-private) because tests
     * live in com.example.spike, outside this package.
     */
    public CognitoDirectoryProvider(DirectoryProperties properties, SecretResolver secrets,
                                    Supplier<CognitoIdentityProviderClient> clientFactory) {
        this(properties, secrets, clientFactory, null);
    }

    public CognitoDirectoryProvider(DirectoryProperties properties,
                                    SecretResolver secrets, String tenantId) {
        this(properties, secrets, null, tenantId);
    }

    private CognitoDirectoryProvider(DirectoryProperties properties,
                                     SecretResolver secrets,
                                     Supplier<CognitoIdentityProviderClient> clientFactory,
                                     String tenantId) {
        this.properties = properties;
        this.secrets = secrets;
        this.clientFactory = clientFactory;
        this.tenantId = tenantId;
    }

    @Override public String source() { return DirectoryProperties.TYPE_COGNITO; }

    @Override
    public List<DirectoryUser> listUsers(String tenantId) {
        DirectoryProperties.Cognito cfg = properties.getCognito();
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        return fetchUsers(cfg, tenant, groupNamesByUsername(cfg));
    }

    @Override
    public List<DirectoryGroup> listGroups(String tenantId) {
        DirectoryProperties.Cognito cfg = properties.getCognito();
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        return fetchGroups(cfg, tenant);
    }

    @Override
    public DirectorySnapshot snapshot(String tenantId, String watermark, boolean fullReconcile) {
        DirectoryProperties.Cognito cfg = properties.getCognito();
        String tenant = LocalConfigDirectoryProvider.effective(tenantId);
        List<DirectoryGroup> groups = fetchGroups(cfg, tenant);
        Map<String, List<String>> groupsByUsername = new HashMap<>();
        for (DirectoryGroup group : groups) {
            for (String member : group.memberIds()) {
                groupsByUsername.computeIfAbsent(member, k -> new ArrayList<>()).add(group.id());
            }
        }
        // Cognito has no delta/list-changes API (ListUsers filter does
        // not cover lastModified): incremental = full snapshot fallback,
        // watermark records the newest userLastModifiedDate seen.
        return new DirectorySnapshot(fetchUsers(cfg, tenant, groupsByUsername), groups,
                List.of(), true, lastWatermark);
    }

    private List<DirectoryUser> fetchUsers(DirectoryProperties.Cognito cfg, String tenant,
                                           Map<String, List<String>> groupsByUsername) {
        List<DirectoryUser> users = new ArrayList<>();
        String paginationToken = null;
        try {
            do {
                ListUsersResponse response = client(cfg).listUsers(ListUsersRequest.builder()
                        .userPoolId(userPoolId(cfg))
                        .limit(pageSize(cfg))
                        .paginationToken(paginationToken)
                        .build());
                for (UserType user : response.users()) {
                    if (user.userLastModifiedDate() != null) {
                        String modified = user.userLastModifiedDate().toString();
                        if (lastWatermark == null
                                || modified.compareTo(lastWatermark) > 0) {
                            lastWatermark = modified;
                        }
                    }
                    String username = user.username();
                    if (username == null || username.isBlank()) {
                        continue;
                    }
                    Map<String, String> attributes = attributes(user);
                    users.add(new DirectoryUser(username,
                            firstNonBlank(attributes.get("sub"), username),
                            displayName(attributes, username),
                            attributes.get("email"),
                            firstNonBlank(attributes.get("custom:department"),
                                    attributes.get("department")),
                            firstNonBlank(attributes.get("custom:title"),
                                    attributes.get("title")),
                            !Boolean.FALSE.equals(user.enabled())
                                    && user.userStatus() != UserStatusType.ARCHIVED,
                            null, groupsByUsername.getOrDefault(username, List.of()), tenant));
                }
                paginationToken = response.paginationToken();
            } while (paginationToken != null && !paginationToken.isBlank());
        } catch (SdkException e) {
            throw new DirectoryException("Cognito ListUsers failed: " + e.getMessage(), e);
        }
        return users;
    }

    private List<DirectoryGroup> fetchGroups(DirectoryProperties.Cognito cfg, String tenant) {
        List<DirectoryGroup> groups = new ArrayList<>();
        String nextToken = null;
        try {
            do {
                ListGroupsResponse response = client(cfg).listGroups(ListGroupsRequest.builder()
                        .userPoolId(userPoolId(cfg))
                        .limit(pageSize(cfg))
                        .nextToken(nextToken)
                        .build());
                for (GroupType group : response.groups()) {
                    String name = group.groupName();
                    if (name == null || name.isBlank()) {
                        continue;
                    }
                    // Cognito groups have no id apart from the name.
                    groups.add(new DirectoryGroup(name, name, name,
                            memberUsernames(cfg, name), tenant));
                }
                nextToken = response.nextToken();
            } while (nextToken != null && !nextToken.isBlank());
        } catch (SdkException e) {
            throw new DirectoryException("Cognito ListGroups failed: " + e.getMessage(), e);
        }
        return groups;
    }

    private Map<String, List<String>> groupNamesByUsername(DirectoryProperties.Cognito cfg) {
        Map<String, List<String>> byUsername = new HashMap<>();
        for (DirectoryGroup group : fetchGroups(cfg, null)) {
            for (String member : group.memberIds()) {
                byUsername.computeIfAbsent(member, k -> new ArrayList<>()).add(group.id());
            }
        }
        return byUsername;
    }

    private List<String> memberUsernames(DirectoryProperties.Cognito cfg, String groupName) {
        List<String> usernames = new ArrayList<>();
        String nextToken = null;
        try {
            do {
                ListUsersInGroupResponse response = client(cfg).listUsersInGroup(
                        ListUsersInGroupRequest.builder()
                                .userPoolId(userPoolId(cfg))
                                .groupName(groupName)
                                .limit(pageSize(cfg))
                                .nextToken(nextToken)
                                .build());
                for (UserType user : response.users()) {
                    if (user.username() != null && !user.username().isBlank()) {
                        usernames.add(user.username());
                    }
                }
                nextToken = response.nextToken();
            } while (nextToken != null && !nextToken.isBlank());
        } catch (SdkException e) {
            return List.of(); // membership is best effort (permission differences)
        }
        return usernames;
    }

    private CognitoIdentityProviderClient client(DirectoryProperties.Cognito cfg) {
        CognitoIdentityProviderClient existing = client;
        if (existing != null) {
            return existing;
        }
        synchronized (this) {
            if (client == null) {
                client = clientFactory != null ? clientFactory.get() : buildClient(cfg);
            }
            return client;
        }
    }

    private CognitoIdentityProviderClient buildClient(DirectoryProperties.Cognito cfg) {
        var builder = CognitoIdentityProviderClient.builder()
                .httpClient(UrlConnectionHttpClient.create());
        if (cfg.getRegion() != null && !cfg.getRegion().isBlank()) {
            builder.region(Region.of(cfg.getRegion().trim()));
        }
        if (cfg.getEndpoint() != null && !cfg.getEndpoint().isBlank()) {
            builder.endpointOverride(URI.create(cfg.getEndpoint().trim()));
        }
        boolean hasAccessKey = cfg.getAccessKeyRef() != null && !cfg.getAccessKeyRef().isBlank();
        boolean hasSecretKey = cfg.getSecretKeyRef() != null && !cfg.getSecretKeyRef().isBlank();
        if (hasAccessKey != hasSecretKey) {
            throw new DirectoryException("Cognito directory credentials need both "
                    + "access-key-ref and secret-key-ref, or neither (default chain)");
        }
        if (hasAccessKey) {
            builder.credentialsProvider(StaticCredentialsProvider.create(
                    AwsBasicCredentials.create(secret(cfg, cfg.getAccessKeyRef()),
                            secret(cfg, cfg.getSecretKeyRef()))));
        }
        try {
            return builder.build();
        } catch (SdkException e) {
            throw new DirectoryException("Cognito client build failed "
                    + "(region/user-pool-id configured?): " + e.getMessage(), e);
        }
    }

    private String secret(DirectoryProperties.Cognito cfg, String ref) {
        if (ref == null || !ref.startsWith("secret://")) {
            throw new DirectoryException("Directory secrets must be secret:// references, not raw values");
        }
        SecretContext.Destination destination = cfg.getEndpoint() != null
                && !cfg.getEndpoint().isBlank()
                ? SecretContext.Destination.fromUrl(cfg.getEndpoint())
                : SecretContext.Destination.of("https",
                        "cognito-idp." + cfg.getRegion()
                                + ".amazonaws.com", 443);
        return secrets.resolve(tenantId == null
                ? SecretContext.operator(SecretContext.Purpose.OPERATOR,
                        destination)
                : SecretContext.tenant(tenantId,
                        SecretContext.Purpose.IDENTITY_DIRECTORY,
                        destination), ref);
    }

    private String userPoolId(DirectoryProperties.Cognito cfg) {
        if (cfg.getUserPoolId() == null || cfg.getUserPoolId().isBlank()) {
            throw new DirectoryException("Cognito directory not configured (region/user-pool-id)");
        }
        return cfg.getUserPoolId().trim();
    }

    private int pageSize(DirectoryProperties.Cognito cfg) {
        return cfg.getPageSize() <= 0 ? 60 : Math.min(cfg.getPageSize(), 60);
    }

    private static Map<String, String> attributes(UserType user) {
        Map<String, String> attributes = new LinkedHashMap<>();
        if (user.hasAttributes()) {
            for (AttributeType attribute : user.attributes()) {
                if (attribute.name() != null && attribute.value() != null
                        && !attribute.value().isBlank()) {
                    attributes.put(attribute.name(), attribute.value());
                }
            }
        }
        return attributes;
    }

    private static String displayName(Map<String, String> attributes, String username) {
        String name = attributes.get("name");
        if (name != null) {
            return name;
        }
        String given = attributes.get("given_name");
        String family = attributes.get("family_name");
        String display = ((given == null ? "" : given) + " " + (family == null ? "" : family)).trim();
        return display.isBlank() ? username : display;
    }

    private static String firstNonBlank(String a, String b) {
        return a != null ? a : b;
    }

    @PreDestroy
    void closeClient() {
        CognitoIdentityProviderClient existing = client;
        if (existing != null) {
            existing.close();
        }
    }
}
