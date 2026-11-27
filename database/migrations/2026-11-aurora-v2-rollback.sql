-- Undo 2026-11-aurora-v2.sql: drops ONLY the tables that script created.
-- WARNING: this deletes all family contacts, follow-up rules, CCMR indicator progress,
-- senior plans and accelerated instruction plans/sessions. Back up first.
IF OBJECT_ID(N'dbo.AcceleratedInstructionSessions', N'U') IS NOT NULL DROP TABLE dbo.AcceleratedInstructionSessions;
IF OBJECT_ID(N'dbo.AcceleratedInstructionPlans', N'U') IS NOT NULL DROP TABLE dbo.AcceleratedInstructionPlans;
IF OBJECT_ID(N'dbo.AcceleratedInstructionUploads', N'U') IS NOT NULL DROP TABLE dbo.AcceleratedInstructionUploads;
IF OBJECT_ID(N'dbo.SeniorReadinessPlans', N'U') IS NOT NULL DROP TABLE dbo.SeniorReadinessPlans;
IF OBJECT_ID(N'dbo.CCMRIndicatorStatus', N'U') IS NOT NULL DROP TABLE dbo.CCMRIndicatorStatus;
IF OBJECT_ID(N'dbo.AttendanceFollowUpRules', N'U') IS NOT NULL DROP TABLE dbo.AttendanceFollowUpRules;
IF OBJECT_ID(N'dbo.FamilyContacts', N'U') IS NOT NULL DROP TABLE dbo.FamilyContacts;
