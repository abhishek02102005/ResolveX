package com.resolvex.dto;

import com.resolvex.enums.TicketPriority;

public class CategoryDto {
    private Long id;
    private String name;
    private String description;
    private Long departmentId;
    private String departmentName;
    private TicketPriority defaultPriority;
    private Boolean active;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public Long getDepartmentId() { return departmentId; }
    public void setDepartmentId(Long departmentId) { this.departmentId = departmentId; }

    public String getDepartmentName() { return departmentName; }
    public void setDepartmentName(String departmentName) { this.departmentName = departmentName; }

    public TicketPriority getDefaultPriority() { return defaultPriority; }
    public void setDefaultPriority(TicketPriority defaultPriority) { this.defaultPriority = defaultPriority; }

    public Boolean getActive() { return active; }
    public void setActive(Boolean active) { this.active = active; }
}
