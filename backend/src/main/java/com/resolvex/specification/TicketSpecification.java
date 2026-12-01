package com.resolvex.specification;

import com.resolvex.entity.Ticket;
import com.resolvex.enums.TicketPriority;
import com.resolvex.enums.TicketStatus;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.util.StringUtils;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

public class TicketSpecification {

    public static Specification<Ticket> withFilters(
            String search,
            TicketStatus status,
            TicketPriority priority,
            Long categoryId,
            Long teamId,
            Long assignedToId,
            Long createdById,
            Long employeeScopeUserId,
            Long managerScopeDeptId,
            Long managerUserId,
            Boolean isOverdue,
            OffsetDateTime startDate,
            OffsetDateTime endDate
    ) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();

            if (StringUtils.hasText(search)) {
                String term = "%" + search.trim().toLowerCase() + "%";
                Predicate codeMatch = cb.like(cb.lower(root.get("ticketCode")), term);
                Predicate titleMatch = cb.like(cb.lower(root.get("title")), term);
                Predicate descMatch = cb.like(cb.lower(root.get("description")), term);
                predicates.add(cb.or(codeMatch, titleMatch, descMatch));
            }

            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }

            if (priority != null) {
                predicates.add(cb.equal(root.get("priority"), priority));
            }

            if (categoryId != null) {
                predicates.add(cb.equal(root.get("category").get("id"), categoryId));
            }

            if (teamId != null) {
                predicates.add(cb.equal(root.get("team").get("id"), teamId));
            }

            if (assignedToId != null) {
                predicates.add(cb.equal(root.get("assignedTo").get("id"), assignedToId));
            }

            if (createdById != null) {
                predicates.add(cb.equal(root.get("createdBy").get("id"), createdById));
            }

            // EMPLOYEE visibility: tickets assigned to them or created by them
            if (employeeScopeUserId != null) {
                var assignedJoin = root.join("assignedTo", JoinType.LEFT);
                Predicate isAssigned = cb.equal(assignedJoin.get("id"), employeeScopeUserId);
                Predicate isCreator = cb.equal(root.get("createdBy").get("id"), employeeScopeUserId);
                predicates.add(cb.or(isAssigned, isCreator));
            }

            // MANAGER visibility: tickets in their department (by category, team, or assignee) or created by them
            if (managerScopeDeptId != null) {
                var catDept = root.join("category", JoinType.LEFT).join("department", JoinType.LEFT);
                var teamDept = root.join("team", JoinType.LEFT).join("department", JoinType.LEFT);
                var assigneeDept = root.join("assignedTo", JoinType.LEFT).join("department", JoinType.LEFT);

                Predicate catMatch = cb.equal(catDept.get("id"), managerScopeDeptId);
                Predicate teamMatch = cb.equal(teamDept.get("id"), managerScopeDeptId);
                Predicate assigneeMatch = cb.equal(assigneeDept.get("id"), managerScopeDeptId);
                Predicate creatorMatch = cb.equal(root.get("createdBy").get("id"), managerUserId);
                predicates.add(cb.or(catMatch, teamMatch, assigneeMatch, creatorMatch));
            }

            if (isOverdue != null) {
                predicates.add(cb.equal(root.get("isOverdue"), isOverdue));
            }

            if (startDate != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), startDate));
            }

            if (endDate != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), endDate));
            }

            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }
}
