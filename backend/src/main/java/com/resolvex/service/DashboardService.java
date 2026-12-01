package com.resolvex.service;

import com.resolvex.dto.DashboardDtos;
import com.resolvex.dto.TicketDtos;
import com.resolvex.entity.Ticket;
import com.resolvex.entity.User;
import com.resolvex.enums.TicketPriority;
import com.resolvex.enums.TicketStatus;
import com.resolvex.repository.TicketRepository;
import com.resolvex.repository.UserRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class DashboardService {

    private final TicketRepository ticketRepository;
    private final UserRepository userRepository;
    private final TicketService ticketService;

    public DashboardService(TicketRepository ticketRepository,
                            UserRepository userRepository,
                            TicketService ticketService) {
        this.ticketRepository = ticketRepository;
        this.userRepository = userRepository;
        this.ticketService = ticketService;
    }

    @Transactional(readOnly = true)
    public DashboardDtos.AdminDashboardDto getAdminDashboard() {
        DashboardDtos.AdminDashboardDto dto = new DashboardDtos.AdminDashboardDto();

        dto.setTotalUsers(userRepository.count());
        long totalTickets = ticketRepository.count();
        dto.setTotalTickets(totalTickets);

        long openCount = ticketRepository.countByStatus(TicketStatus.OPEN) + ticketRepository.countByStatus(TicketStatus.REOPENED);
        long assignedCount = ticketRepository.countByStatus(TicketStatus.ASSIGNED);
        dto.setOpenTickets(openCount + assignedCount);
        dto.setInProgressTickets(ticketRepository.countByStatus(TicketStatus.IN_PROGRESS) + ticketRepository.countByStatus(TicketStatus.ON_HOLD));

        long resolvedCount = ticketRepository.countByStatus(TicketStatus.RESOLVED) + ticketRepository.countByStatus(TicketStatus.CLOSED);
        dto.setResolvedTickets(resolvedCount);

        long overdueCount = ticketRepository.countByIsOverdueTrue();
        dto.setOverdueTickets(overdueCount);

        double compliance = totalTickets > 0
                ? Math.max(0.0, Math.min(100.0, ((double) (totalTickets - overdueCount) / totalTickets) * 100.0))
                : 100.0;
        dto.setSlaComplianceRate(Math.round(compliance * 10.0) / 10.0);

        List<DashboardDtos.ChartDataPoint> statusPoints = new ArrayList<>();
        for (TicketStatus status : TicketStatus.values()) {
            statusPoints.add(new DashboardDtos.ChartDataPoint(status.name(), ticketRepository.countByStatus(status)));
        }
        dto.setTicketsByStatus(statusPoints);

        List<DashboardDtos.ChartDataPoint> priorityPoints = new ArrayList<>();
        for (TicketPriority priority : TicketPriority.values()) {
            priorityPoints.add(new DashboardDtos.ChartDataPoint(priority.name(), ticketRepository.countByPriority(priority)));
        }
        dto.setTicketsByPriority(priorityPoints);

        OffsetDateTime sevenDaysAgo = OffsetDateTime.now().minusDays(7);
        List<Object[]> trendRows = ticketRepository.countTicketsTrendLastDays(sevenDaysAgo);
        List<DashboardDtos.ChartDataPoint> trendPoints = new ArrayList<>();
        for (Object[] row : trendRows) {
            String dateLabel = String.valueOf(row[0]);
            Number count = (Number) row[1];
            trendPoints.add(new DashboardDtos.ChartDataPoint(dateLabel, count));
        }
        if (trendPoints.isEmpty()) {
            trendPoints.add(new DashboardDtos.ChartDataPoint("Today", totalTickets));
        }
        dto.setTicketsTrend(trendPoints);

        List<User> employees = userRepository.findAllActiveEmployees();
        List<DashboardDtos.WorkloadItem> workloads = employees.stream().map(emp -> {
            long active = ticketRepository.countActiveTicketsByAssignedTo(emp.getId());
            long empResolved = ticketRepository.countResolvedTicketsByAssignedToId(emp.getId());
            return new DashboardDtos.WorkloadItem(emp.getId(), emp.getFullName(), emp.getEmail(), active, empResolved);
        }).collect(Collectors.toList());
        dto.setTeamWorkloads(workloads);

        return dto;
    }

    @Transactional(readOnly = true)
    public DashboardDtos.ManagerDashboardDto getManagerDashboard(Long managerUserId) {
        DashboardDtos.ManagerDashboardDto dto = new DashboardDtos.ManagerDashboardDto();

        User manager = userRepository.findById(managerUserId).orElse(null);
        Long deptId = manager != null && manager.getDepartment() != null ? manager.getDepartment().getId() : null;

        List<User> teamEmployees = deptId != null
                ? userRepository.findByDepartmentId(deptId)
                : userRepository.findAllActiveEmployees();

        List<DashboardDtos.WorkloadItem> workloads = new ArrayList<>();
        for (User emp : teamEmployees) {
            if ("EMPLOYEE".equalsIgnoreCase(emp.getRole().getName().name()) && Boolean.TRUE.equals(emp.getActive())) {
                long active = ticketRepository.countActiveTicketsByAssignedTo(emp.getId());
                long empResolved = ticketRepository.countResolvedTicketsByAssignedToId(emp.getId());
                workloads.add(new DashboardDtos.WorkloadItem(emp.getId(), emp.getFullName(), emp.getEmail(), active, empResolved));
            }
        }
        dto.setEmployeeWorkloads(workloads);

        List<Ticket> deptTickets = deptId != null
                ? ticketRepository.findAllByDepartmentScope(deptId)
                : ticketRepository.findAll();

        long activeCount = deptTickets.stream()
                .filter(t -> t.getStatus() != TicketStatus.RESOLVED && t.getStatus() != TicketStatus.CLOSED)
                .count();
        long pendingCount = deptTickets.stream()
                .filter(t -> t.getStatus() == TicketStatus.OPEN || t.getStatus() == TicketStatus.ASSIGNED || t.getStatus() == TicketStatus.REOPENED)
                .count();
        long resolvedCount = deptTickets.stream()
                .filter(t -> t.getStatus() == TicketStatus.RESOLVED || t.getStatus() == TicketStatus.CLOSED)
                .count();
        long overdueCount = deptTickets.stream()
                .filter(t -> Boolean.TRUE.equals(t.getIsOverdue()))
                .count();

        dto.setTeamActiveTickets(activeCount);
        dto.setTeamPendingTickets(pendingCount);
        dto.setTeamResolvedTickets(resolvedCount);
        dto.setTeamOverdueTickets(overdueCount);

        long total = deptTickets.size();
        double compliance = total > 0
                ? Math.max(0.0, Math.min(100.0, ((double) (total - overdueCount) / total) * 100.0))
                : 100.0;
        dto.setSlaCompliancePercentage(Math.round(compliance * 10.0) / 10.0);

        List<DashboardDtos.ChartDataPoint> priorityPoints = new ArrayList<>();
        for (TicketPriority priority : TicketPriority.values()) {
            long count = deptTickets.stream().filter(t -> t.getPriority() == priority).count();
            priorityPoints.add(new DashboardDtos.ChartDataPoint(priority.name(), count));
        }
        dto.setTicketsByPriority(priorityPoints);

        List<DashboardDtos.ChartDataPoint> statusPoints = new ArrayList<>();
        for (TicketStatus status : TicketStatus.values()) {
            long count = deptTickets.stream().filter(t -> t.getStatus() == status).count();
            statusPoints.add(new DashboardDtos.ChartDataPoint(status.name(), count));
        }
        dto.setTicketsByStatus(statusPoints);

        return dto;
    }

    @Transactional(readOnly = true)
    public DashboardDtos.EmployeeDashboardDto getEmployeeDashboard(Long employeeUserId) {
        DashboardDtos.EmployeeDashboardDto dto = new DashboardDtos.EmployeeDashboardDto();

        dto.setMyAssignedTickets(ticketRepository.countActiveTicketsByAssignedTo(employeeUserId));
        dto.setMyInProgressTickets(ticketRepository.countByAssignedToIdAndStatus(employeeUserId, TicketStatus.IN_PROGRESS));
        dto.setMyResolvedTickets(ticketRepository.countResolvedTicketsByAssignedToId(employeeUserId));
        dto.setMyOverdueTickets(ticketRepository.countActiveOverdueTicketsByAssignedToId(employeeUserId));

        Pageable recentPage = PageRequest.of(0, 5, Sort.by(Sort.Direction.DESC, "createdAt"));
        Page<Ticket> page = ticketRepository.findByAssignedToId(employeeUserId, recentPage);
        dto.setRecentTickets(page.getContent().stream().map(ticketService::toDto).collect(Collectors.toList()));

        List<Ticket> deadlines = ticketRepository.findUpcomingDeadlinesByAssignedToId(employeeUserId, PageRequest.of(0, 5));
        dto.setUpcomingDeadlines(deadlines.stream().map(ticketService::toDto).collect(Collectors.toList()));

        return dto;
    }

    @Transactional(readOnly = true)
    public DashboardDtos.CustomerDashboardDto getCustomerDashboard(Long customerUserId) {
        DashboardDtos.CustomerDashboardDto dto = new DashboardDtos.CustomerDashboardDto();

        dto.setTotalTickets(ticketRepository.countByCreatedById(customerUserId));
        dto.setOpenTickets(ticketRepository.countActiveTicketsByCreatedById(customerUserId));
        dto.setResolvedTickets(ticketRepository.countResolvedTicketsByCreatedById(customerUserId));

        Pageable pageable = PageRequest.of(0, 5, Sort.by(Sort.Direction.DESC, "createdAt"));
        Page<Ticket> page = ticketRepository.findByCreatedById(customerUserId, pageable);
        dto.setRecentTickets(page.getContent().stream().map(ticketService::toDto).collect(Collectors.toList()));

        return dto;
    }
}
