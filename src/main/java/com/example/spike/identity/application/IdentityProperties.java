package com.example.spike.identity.application;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * {@code spike.identity.users[i].*} / {@code spike.identity.groups[i].*}
 * configuration for the identity stand-in directory (see
 * {@link com.example.spike.identity.domain.IdentityDefaults} — replace with
 * OIDC/user-directory integration later). Empty configuration falls back to
 * the seed directory.
 */
@Component
@ConfigurationProperties(prefix = "spike.identity")
public class IdentityProperties {

    public static class User {
        private String id;
        private String label;
        private String email;
        private List<String> groups = List.of();

        public User() {
        }

        public User(String id, String label, String email, List<String> groups) {
            this.id = id;
            this.label = label;
            this.email = email;
            this.groups = groups == null ? List.of() : groups;
        }

        public String getId() {
            return id;
        }

        public void setId(String id) {
            this.id = id;
        }

        public String getLabel() {
            return label;
        }

        public void setLabel(String label) {
            this.label = label;
        }

        public String getEmail() {
            return email;
        }

        public void setEmail(String email) {
            this.email = email;
        }

        public List<String> getGroups() {
            return groups;
        }

        public void setGroups(List<String> groups) {
            this.groups = groups == null ? List.of() : groups;
        }
    }

    public static class Group {
        private String id;
        private String label;

        public Group() {
        }

        public Group(String id, String label) {
            this.id = id;
            this.label = label;
        }

        public String getId() {
            return id;
        }

        public void setId(String id) {
            this.id = id;
        }

        public String getLabel() {
            return label;
        }

        public void setLabel(String label) {
            this.label = label;
        }
    }

    private List<User> users = List.of();
    private List<Group> groups = List.of();

    public List<User> getUsers() {
        return users;
    }

    public void setUsers(List<User> users) {
        this.users = users == null ? List.of() : users;
    }

    public List<Group> getGroups() {
        return groups;
    }

    public void setGroups(List<Group> groups) {
        this.groups = groups == null ? List.of() : groups;
    }
}
