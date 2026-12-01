package com.resolvex.controller;

import com.resolvex.dto.ApiResponse;
import com.resolvex.dto.AuthDtos;
import com.resolvex.dto.CategoryDto;
import com.resolvex.entity.Category;
import com.resolvex.entity.Department;
import com.resolvex.repository.CategoryRepository;
import com.resolvex.security.UserPrincipal;
import com.resolvex.service.TeamService;
import com.resolvex.service.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api")
@Tag(name = "Organization & Users", description = "User management, teams, departments, and ticket categories")
public class UserController {

    private final UserService userService;
    private final TeamService teamService;
    private final CategoryRepository categoryRepository;

    public UserController(UserService userService, TeamService teamService, CategoryRepository categoryRepository) {
        this.userService = userService;
        this.teamService = teamService;
        this.categoryRepository = categoryRepository;
    }

    @GetMapping("/users")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    @Operation(summary = "Get all users (Admin/Manager)")
    public ResponseEntity<ApiResponse<List<AuthDtos.UserDto>>> getAllUsers() {
        return ResponseEntity.ok(ApiResponse.success(userService.getAllUsers()));
    }

    @PostMapping("/users")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Provision a new staff or customer user account (Admin only)")
    public ResponseEntity<ApiResponse<AuthDtos.UserDto>> createUser(
            @Valid @RequestBody AuthDtos.AdminCreateUserRequest request,
            @AuthenticationPrincipal UserPrincipal currentUser) {
        AuthDtos.UserDto created = userService.createUserByAdmin(request, currentUser.getId());
        return ResponseEntity.ok(ApiResponse.success("User account created", created));
    }

    @GetMapping("/users/{id}")
    @Operation(summary = "Get user by ID (Admin, Manager, or own profile)")
    public ResponseEntity<ApiResponse<AuthDtos.UserDto>> getUserById(
            @PathVariable Long id,
            @AuthenticationPrincipal UserPrincipal currentUser) {
        boolean isPrivileged = "ADMIN".equalsIgnoreCase(currentUser.getRole())
                || "MANAGER".equalsIgnoreCase(currentUser.getRole());
        if (!isPrivileged && !currentUser.getId().equals(id)) {
            throw new AccessDeniedException("You are not authorized to view another user's profile");
        }
        return ResponseEntity.ok(ApiResponse.success(userService.getUserById(id)));
    }

    @PatchMapping("/users/{id}/role")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Update user role and department assignment (Admin only)")
    public ResponseEntity<ApiResponse<AuthDtos.UserDto>> updateUserRole(
            @PathVariable Long id,
            @Valid @RequestBody AuthDtos.UpdateUserRoleRequest request,
            @AuthenticationPrincipal UserPrincipal currentUser) {
        AuthDtos.UserDto updated = userService.updateUserRole(id, request, currentUser.getId());
        return ResponseEntity.ok(ApiResponse.success("User role updated", updated));
    }

    @PatchMapping("/users/{id}/toggle-active")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Toggle user active/deactivated status (Admin only)")
    public ResponseEntity<ApiResponse<AuthDtos.UserDto>> toggleUserActive(
            @PathVariable Long id,
            @AuthenticationPrincipal UserPrincipal currentUser) {
        AuthDtos.UserDto updated = userService.toggleUserActive(id, currentUser.getId());
        return ResponseEntity.ok(ApiResponse.success("User status updated", updated));
    }

    @GetMapping("/departments")
    @Operation(summary = "Get all organizational departments")
    public ResponseEntity<ApiResponse<List<Department>>> getDepartments() {
        return ResponseEntity.ok(ApiResponse.success(teamService.getAllDepartments()));
    }

    @GetMapping("/teams")
    @Operation(summary = "Get all support and engineering teams")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> getTeams() {
        return ResponseEntity.ok(ApiResponse.success(teamService.getAllTeams()));
    }

    @PostMapping("/teams")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Create a team (Admin only)")
    public ResponseEntity<ApiResponse<Map<String, Object>>> createTeam(@RequestBody Map<String, Object> body) {
        String name = (String) body.get("name");
        Long deptId = body.get("departmentId") != null && !body.get("departmentId").toString().isBlank()
                ? Long.valueOf(body.get("departmentId").toString()) : null;
        String desc = (String) body.get("description");
        return ResponseEntity.ok(ApiResponse.success("Team created", teamService.createTeam(name, deptId, desc)));
    }

    @GetMapping("/teams/{teamId}/members")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER', 'EMPLOYEE')")
    @Operation(summary = "Get team members (Staff only)")
    public ResponseEntity<ApiResponse<List<Map<String, Object>>>> getTeamMembers(@PathVariable Long teamId) {
        return ResponseEntity.ok(ApiResponse.success(teamService.getTeamMembers(teamId)));
    }

    @PostMapping("/teams/{teamId}/members")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    @Operation(summary = "Add staff member to team")
    public ResponseEntity<ApiResponse<String>> addTeamMember(
            @PathVariable Long teamId,
            @RequestBody Map<String, Object> body) {
        Long userId = Long.valueOf(body.get("userId").toString());
        Boolean isLead = body.get("isTeamLead") != null && Boolean.parseBoolean(body.get("isTeamLead").toString());
        teamService.addTeamMember(teamId, userId, isLead);
        return ResponseEntity.ok(ApiResponse.success("Member added to team", "OK"));
    }

    @DeleteMapping("/teams/{teamId}/members/{userId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    @Operation(summary = "Remove member from team")
    public ResponseEntity<ApiResponse<String>> removeTeamMember(@PathVariable Long teamId, @PathVariable Long userId) {
        teamService.removeTeamMember(teamId, userId);
        return ResponseEntity.ok(ApiResponse.success("Member removed from team", "OK"));
    }

    @GetMapping("/categories")
    @Transactional(readOnly = true)
    @Operation(summary = "Get active ticket categories")
    public ResponseEntity<ApiResponse<List<CategoryDto>>> getCategories() {
        List<CategoryDto> dtos = categoryRepository.findByActiveTrue().stream().map(this::toCategoryDto).collect(Collectors.toList());
        return ResponseEntity.ok(ApiResponse.success(dtos));
    }

    private CategoryDto toCategoryDto(Category c) {
        CategoryDto dto = new CategoryDto();
        dto.setId(c.getId());
        dto.setName(c.getName());
        dto.setDescription(c.getDescription());
        if (c.getDepartment() != null) {
            dto.setDepartmentId(c.getDepartment().getId());
            dto.setDepartmentName(c.getDepartment().getName());
        }
        dto.setDefaultPriority(c.getDefaultPriority());
        dto.setActive(c.getActive());
        return dto;
    }
}
