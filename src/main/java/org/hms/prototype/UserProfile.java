package org.hms.prototype;

public class UserProfile {

    private String name;
    private String role;
    private String linkCode;

    public UserProfile() {
        // Required empty constructor for Firestore
    }

    public UserProfile(String name, String role, String linkCode) {
        this.name = name;
        this.role = role;
        this.linkCode = linkCode;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public String getLinkCode() {
        return linkCode;
    }

    public void setLinkCode(String linkCode) {
        this.linkCode = linkCode;
    }
}
