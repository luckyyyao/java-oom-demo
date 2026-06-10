package com.oom.demo.model;

public class OomScenario {

    private final String name;
    private final String type;
    private final String errorMessage;
    private final String jvmArgs;
    private final String description;
    private final String endpoint;

    public OomScenario(String name, String type, String errorMessage,
                       String jvmArgs, String description, String endpoint) {
        this.name = name;
        this.type = type;
        this.errorMessage = errorMessage;
        this.jvmArgs = jvmArgs;
        this.description = description;
        this.endpoint = endpoint;
    }

    public String getName() { return name; }
    public String getType() { return type; }
    public String getErrorMessage() { return errorMessage; }
    public String getJvmArgs() { return jvmArgs; }
    public String getDescription() { return description; }
    public String getEndpoint() { return endpoint; }
}
