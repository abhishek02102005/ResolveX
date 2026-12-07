-- ResolveX V3 Production-Safe Reference Data
-- Seeds ONLY non-sensitive lookup/reference metadata (roles, departments, teams, categories, SLA policies).
-- Demo users and sample tickets are intentionally excluded from production Flyway migrations.

INSERT INTO roles (id, name, description) VALUES
(1, 'ADMIN', 'System Administrator with full access to all settings and records'),
(2, 'MANAGER', 'Department or Team Manager managing workloads and assignments'),
(3, 'EMPLOYEE', 'Support Agent / Technical Specialist working on assigned tickets'),
(4, 'CUSTOMER', 'End-user / Requester submitting tickets and viewing their status')
ON CONFLICT DO NOTHING;

INSERT INTO departments (id, name, description) VALUES
(1, 'Information Technology', 'Core infrastructure, corporate devices, network, and security'),
(2, 'Operations & Support', 'Customer tier-2 support, incident triage, and service desk operations'),
(3, 'Engineering & DevOps', 'Application software bug triage, cloud services, and deployments'),
(4, 'Human Resources', 'Internal employee equipment, onboarding, and workspace management')
ON CONFLICT DO NOTHING;

INSERT INTO teams (id, name, department_id, description) VALUES
(1, 'Infrastructure & Cloud', 1, 'Server infrastructure, cloud platforms, and data pipelines'),
(2, 'Workplace Tech & Helpdesk', 1, 'Laptops, internal network, VPN, and office peripherals'),
(3, 'Incident Response & Ops', 2, 'High-priority incident response and customer operational queries'),
(4, 'Application Support', 3, 'Core web application bugs, database integrity, and API issues')
ON CONFLICT DO NOTHING;

INSERT INTO categories (id, name, description, department_id, default_priority, active) VALUES
(1, 'Hardware & Peripherals', 'Physical devices, monitors, docking stations, and peripherals', 1, 'MEDIUM', TRUE),
(2, 'Network & Remote Access', 'VPN, office Wi-Fi, DNS, and connectivity issues', 1, 'HIGH', TRUE),
(3, 'Cloud Infrastructure', 'AWS/GCP resources, databases, container clusters, and VPCs', 1, 'CRITICAL', TRUE),
(4, 'Software Applications', 'Internal SaaS, productivity tools, and license activations', 2, 'MEDIUM', TRUE),
(5, 'Account & Security Access', 'Password resets, role upgrades, 2FA, and SSO login', 2, 'HIGH', TRUE),
(6, 'Billing & Invoicing', 'Enterprise subscription billing, invoice queries, and payments', 2, 'LOW', TRUE),
(7, 'Bug & Technical Defect', 'Reported software bugs, API exceptions, and regressions', 3, 'HIGH', TRUE)
ON CONFLICT DO NOTHING;

INSERT INTO sla_policies (id, name, priority, max_response_hours, max_resolution_hours, escalation_threshold_hours, is_active) VALUES
(1, 'Critical Outage SLA', 'CRITICAL', 1, 4, 3, TRUE),
(2, 'High Priority Incident SLA', 'HIGH', 2, 8, 6, TRUE),
(3, 'Standard Business SLA', 'MEDIUM', 4, 24, 20, TRUE),
(4, 'Low Priority Request SLA', 'LOW', 8, 48, 40, TRUE)
ON CONFLICT DO NOTHING;

-- Synchronize PostgreSQL BIGSERIAL sequences cleanly
SELECT setval(pg_get_serial_sequence('roles', 'id'), COALESCE((SELECT MAX(id) FROM roles), 1), TRUE);
SELECT setval(pg_get_serial_sequence('departments', 'id'), COALESCE((SELECT MAX(id) FROM departments), 1), TRUE);
SELECT setval(pg_get_serial_sequence('teams', 'id'), COALESCE((SELECT MAX(id) FROM teams), 1), TRUE);
SELECT setval(pg_get_serial_sequence('users', 'id'), COALESCE((SELECT MAX(id) FROM users), 1), TRUE);
SELECT setval(pg_get_serial_sequence('categories', 'id'), COALESCE((SELECT MAX(id) FROM categories), 1), TRUE);
SELECT setval(pg_get_serial_sequence('sla_policies', 'id'), COALESCE((SELECT MAX(id) FROM sla_policies), 1), TRUE);
SELECT setval(pg_get_serial_sequence('tickets', 'id'), COALESCE((SELECT MAX(id) FROM tickets), 1), TRUE);
SELECT setval(pg_get_serial_sequence('knowledge_articles', 'id'), COALESCE((SELECT MAX(id) FROM knowledge_articles), 1), TRUE);
