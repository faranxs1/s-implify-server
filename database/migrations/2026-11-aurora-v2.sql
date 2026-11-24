-- =============================================================================
-- Aurora v2: new tables for Chronic absence, Senior readiness and
-- Accelerated instruction.
--
-- * Additive only: creates new tables, does not change or drop existing ones.
-- * Safe to run more than once (each table is created only if missing).
-- * Run on a TEST database first. Do not run on production until approved.
-- =============================================================================

SET ANSI_NULLS ON;
SET QUOTED_IDENTIFIER ON;
GO

-- -----------------------------------------------------------------------------
-- 1. CHRONIC ABSENCE
-- -----------------------------------------------------------------------------

-- Contacts that staff made with a student's family (calls, texts, emails, visits).
-- The app only records contacts; it never sends messages itself.
GO
IF OBJECT_ID(N'dbo.FamilyContacts', N'U') IS NULL
CREATE TABLE dbo.FamilyContacts (
    FamilyContactId   INT IDENTITY(1,1) NOT NULL,
    DistrictId        INT NOT NULL,
    AcademicYearId    INT NOT NULL,
    LocalId           NVARCHAR(50) NOT NULL,
    Reason            NVARCHAR(30) NOT NULL CONSTRAINT DF_FamilyContacts_Reason DEFAULT N'Attendance',
    ContactType       NVARCHAR(20) NOT NULL,
    Outcome           NVARCHAR(30) NULL,
    ContactedAt       DATETIME2 NOT NULL,
    Notes             NVARCHAR(1000) NULL,
    LoggedByUserId    INT NULL,
    LoggedByName      NVARCHAR(150) NULL,
    IsDeleted         BIT NOT NULL CONSTRAINT DF_FamilyContacts_IsDeleted DEFAULT 0,
    CreatedAt         DATETIME2 NOT NULL CONSTRAINT DF_FamilyContacts_CreatedAt DEFAULT SYSUTCDATETIME(),
    UpdatedAt         DATETIME2 NOT NULL CONSTRAINT DF_FamilyContacts_UpdatedAt DEFAULT SYSUTCDATETIME(),
    CONSTRAINT PK_FamilyContacts PRIMARY KEY (FamilyContactId),
    CONSTRAINT FK_FamilyContacts_District FOREIGN KEY (DistrictId) REFERENCES dbo.Districts(DistrictId),
    CONSTRAINT FK_FamilyContacts_AcademicYear FOREIGN KEY (AcademicYearId) REFERENCES dbo.AcademicYears(AcademicYearId),
    CONSTRAINT FK_FamilyContacts_User FOREIGN KEY (LoggedByUserId) REFERENCES dbo.Users(UserId),
    CONSTRAINT CK_FamilyContacts_Reason CHECK (Reason IN (N'Attendance', N'AcceleratedInstruction', N'SeniorReadiness', N'Other')),
    CONSTRAINT CK_FamilyContacts_Type CHECK (ContactType IN (N'Call', N'Text', N'Email', N'Letter', N'Meeting', N'HomeVisit')),
    CONSTRAINT CK_FamilyContacts_Outcome CHECK (Outcome IS NULL OR Outcome IN (N'Reached', N'LeftMessage', N'NoAnswer', N'WrongNumber', N'MeetingScheduled'))
);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'IX_FamilyContacts_Student' AND object_id = OBJECT_ID(N'dbo.FamilyContacts'))
CREATE INDEX IX_FamilyContacts_Student
    ON dbo.FamilyContacts (DistrictId, AcademicYearId, LocalId, ContactedAt DESC)
    WHERE IsDeleted = 0;

-- What should happen when a student's absence rate crosses a level.
-- These rules only decide the "next step" shown to staff; nothing is sent automatically.
GO
IF OBJECT_ID(N'dbo.AttendanceFollowUpRules', N'U') IS NULL
CREATE TABLE dbo.AttendanceFollowUpRules (
    AttendanceFollowUpRuleId INT IDENTITY(1,1) NOT NULL,
    DistrictId        INT NOT NULL,
    ActionCode        NVARCHAR(30) NOT NULL,
    AbsencePct        DECIMAL(5,2) NOT NULL,
    IsEnabled         BIT NOT NULL CONSTRAINT DF_AttendanceFollowUpRules_IsEnabled DEFAULT 1,
    UpdatedBy         NVARCHAR(150) NULL,
    CreatedAt         DATETIME2 NOT NULL CONSTRAINT DF_AttendanceFollowUpRules_CreatedAt DEFAULT SYSUTCDATETIME(),
    UpdatedAt         DATETIME2 NOT NULL CONSTRAINT DF_AttendanceFollowUpRules_UpdatedAt DEFAULT SYSUTCDATETIME(),
    CONSTRAINT PK_AttendanceFollowUpRules PRIMARY KEY (AttendanceFollowUpRuleId),
    CONSTRAINT FK_AttendanceFollowUpRules_District FOREIGN KEY (DistrictId) REFERENCES dbo.Districts(DistrictId),
    CONSTRAINT UQ_AttendanceFollowUpRules UNIQUE (DistrictId, ActionCode),
    CONSTRAINT CK_AttendanceFollowUpRules_Action CHECK (ActionCode IN (N'ContactFamily', N'CounselorTask', N'AttendanceMeeting')),
    CONSTRAINT CK_AttendanceFollowUpRules_Pct CHECK (AbsencePct > 0 AND AbsencePct <= 100)
);

-- -----------------------------------------------------------------------------
-- 2. SENIOR READINESS (CCMR)
-- -----------------------------------------------------------------------------

-- Progress on each CCMR indicator for each student (one row per student per indicator per year).
GO
IF OBJECT_ID(N'dbo.CCMRIndicatorStatus', N'U') IS NULL
CREATE TABLE dbo.CCMRIndicatorStatus (
    CCMRIndicatorStatusId INT IDENTITY(1,1) NOT NULL,
    DistrictId        INT NOT NULL,
    AcademicYearId    INT NOT NULL,
    LocalId           NVARCHAR(50) NOT NULL,
    IndicatorCode     NVARCHAR(30) NOT NULL,
    Status            NVARCHAR(20) NOT NULL,
    Score             DECIMAL(7,2) NULL,
    ProgressNote      NVARCHAR(200) NULL,
    Source            NVARCHAR(10) NOT NULL CONSTRAINT DF_CCMRIndicatorStatus_Source DEFAULT N'App',
    UpdatedBy         NVARCHAR(150) NULL,
    CreatedAt         DATETIME2 NOT NULL CONSTRAINT DF_CCMRIndicatorStatus_CreatedAt DEFAULT SYSUTCDATETIME(),
    UpdatedAt         DATETIME2 NOT NULL CONSTRAINT DF_CCMRIndicatorStatus_UpdatedAt DEFAULT SYSUTCDATETIME(),
    CONSTRAINT PK_CCMRIndicatorStatus PRIMARY KEY (CCMRIndicatorStatusId),
    CONSTRAINT FK_CCMRIndicatorStatus_District FOREIGN KEY (DistrictId) REFERENCES dbo.Districts(DistrictId),
    CONSTRAINT FK_CCMRIndicatorStatus_AcademicYear FOREIGN KEY (AcademicYearId) REFERENCES dbo.AcademicYears(AcademicYearId),
    CONSTRAINT UQ_CCMRIndicatorStatus UNIQUE (DistrictId, AcademicYearId, LocalId, IndicatorCode),
    CONSTRAINT CK_CCMRIndicatorStatus_Indicator CHECK (IndicatorCode IN (
        N'TSIA_RW', N'TSIA_MATH', N'SAT_ACT', N'DUAL_CREDIT', N'AP_IB', N'IBC',
        N'MILITARY', N'ASSOCIATE', N'ONRAMPS', N'COLLEGE_PREP', N'IEP_WORKFORCE', N'LEVEL_I_II')),
    CONSTRAINT CK_CCMRIndicatorStatus_Status CHECK (Status IN (N'Met', N'InProgress', N'NotStarted')),
    CONSTRAINT CK_CCMRIndicatorStatus_Source CHECK (Source IN (N'App', N'Upload'))
);

-- A counselor's next step for one senior (one current plan per student per year).
GO
IF OBJECT_ID(N'dbo.SeniorReadinessPlans', N'U') IS NULL
CREATE TABLE dbo.SeniorReadinessPlans (
    SeniorReadinessPlanId INT IDENTITY(1,1) NOT NULL,
    DistrictId        INT NOT NULL,
    AcademicYearId    INT NOT NULL,
    LocalId           NVARCHAR(50) NOT NULL,
    CounselorUserId   INT NULL,
    CounselorName     NVARCHAR(150) NULL,
    FocusIndicatorCode NVARCHAR(30) NULL,
    NextStep          NVARCHAR(300) NULL,
    DueDate           DATE NULL,
    Status            NVARCHAR(20) NOT NULL CONSTRAINT DF_SeniorReadinessPlans_Status DEFAULT N'Open',
    UpdatedBy         NVARCHAR(150) NULL,
    CreatedAt         DATETIME2 NOT NULL CONSTRAINT DF_SeniorReadinessPlans_CreatedAt DEFAULT SYSUTCDATETIME(),
    UpdatedAt         DATETIME2 NOT NULL CONSTRAINT DF_SeniorReadinessPlans_UpdatedAt DEFAULT SYSUTCDATETIME(),
    CONSTRAINT PK_SeniorReadinessPlans PRIMARY KEY (SeniorReadinessPlanId),
    CONSTRAINT FK_SeniorReadinessPlans_District FOREIGN KEY (DistrictId) REFERENCES dbo.Districts(DistrictId),
    CONSTRAINT FK_SeniorReadinessPlans_AcademicYear FOREIGN KEY (AcademicYearId) REFERENCES dbo.AcademicYears(AcademicYearId),
    CONSTRAINT FK_SeniorReadinessPlans_Counselor FOREIGN KEY (CounselorUserId) REFERENCES dbo.Users(UserId),
    CONSTRAINT UQ_SeniorReadinessPlans UNIQUE (DistrictId, AcademicYearId, LocalId),
    CONSTRAINT CK_SeniorReadinessPlans_Status CHECK (Status IN (N'Open', N'Done'))
);

-- -----------------------------------------------------------------------------
-- 3. ACCELERATED INSTRUCTION (HB 1416)
-- -----------------------------------------------------------------------------

-- Each spreadsheet upload of plans or sessions (kept so an upload can be traced or undone).
GO
IF OBJECT_ID(N'dbo.AcceleratedInstructionUploads', N'U') IS NULL
CREATE TABLE dbo.AcceleratedInstructionUploads (
    AcceleratedInstructionUploadId INT IDENTITY(1,1) NOT NULL,
    DistrictId        INT NOT NULL,
    AcademicYearId    INT NOT NULL,
    UploadType        NVARCHAR(10) NOT NULL,
    FileName          NVARCHAR(260) NOT NULL,
    RowsInserted      INT NOT NULL CONSTRAINT DF_AIUploads_Inserted DEFAULT 0,
    RowsUpdated       INT NOT NULL CONSTRAINT DF_AIUploads_Updated DEFAULT 0,
    RowsSkipped       INT NOT NULL CONSTRAINT DF_AIUploads_Skipped DEFAULT 0,
    ErrorSummary      NVARCHAR(MAX) NULL,
    UploadedBy        NVARCHAR(150) NULL,
    CreatedAt         DATETIME2 NOT NULL CONSTRAINT DF_AIUploads_CreatedAt DEFAULT SYSUTCDATETIME(),
    CONSTRAINT PK_AcceleratedInstructionUploads PRIMARY KEY (AcceleratedInstructionUploadId),
    CONSTRAINT FK_AIUploads_District FOREIGN KEY (DistrictId) REFERENCES dbo.Districts(DistrictId),
    CONSTRAINT FK_AIUploads_AcademicYear FOREIGN KEY (AcademicYearId) REFERENCES dbo.AcademicYears(AcademicYearId),
    CONSTRAINT CK_AIUploads_Type CHECK (UploadType IN (N'Plans', N'Sessions'))
);

-- One accelerated instruction plan per student per subject per year.
GO
IF OBJECT_ID(N'dbo.AcceleratedInstructionPlans', N'U') IS NULL
CREATE TABLE dbo.AcceleratedInstructionPlans (
    AcceleratedInstructionPlanId INT IDENTITY(1,1) NOT NULL,
    DistrictId        INT NOT NULL,
    AcademicYearId    INT NOT NULL,
    LocalId           NVARCHAR(50) NOT NULL,
    FirstName         NVARCHAR(100) NULL,
    LastName          NVARCHAR(100) NULL,
    CampusCode        NVARCHAR(50) NULL,
    GradeCode         NVARCHAR(10) NULL,
    SubjectCode       NVARCHAR(30) NOT NULL,
    CourseName        NVARCHAR(100) NULL,
    PlannedHours      DECIMAL(5,1) NOT NULL CONSTRAINT DF_AIPlans_PlannedHours DEFAULT 15,
    TutorName         NVARCHAR(150) NULL,
    TutorUserId       INT NULL,
    GroupSize         TINYINT NULL,
    StartScore        DECIMAL(6,2) NULL,
    CurrentScore      DECIMAL(6,2) NULL,
    PlanStatus        NVARCHAR(20) NOT NULL CONSTRAINT DF_AIPlans_Status DEFAULT N'Active',
    Source            NVARCHAR(10) NOT NULL CONSTRAINT DF_AIPlans_Source DEFAULT N'App',
    AcceleratedInstructionUploadId INT NULL,
    UpdatedBy         NVARCHAR(150) NULL,
    CreatedAt         DATETIME2 NOT NULL CONSTRAINT DF_AIPlans_CreatedAt DEFAULT SYSUTCDATETIME(),
    UpdatedAt         DATETIME2 NOT NULL CONSTRAINT DF_AIPlans_UpdatedAt DEFAULT SYSUTCDATETIME(),
    CONSTRAINT PK_AcceleratedInstructionPlans PRIMARY KEY (AcceleratedInstructionPlanId),
    CONSTRAINT FK_AIPlans_District FOREIGN KEY (DistrictId) REFERENCES dbo.Districts(DistrictId),
    CONSTRAINT FK_AIPlans_AcademicYear FOREIGN KEY (AcademicYearId) REFERENCES dbo.AcademicYears(AcademicYearId),
    CONSTRAINT FK_AIPlans_Tutor FOREIGN KEY (TutorUserId) REFERENCES dbo.Users(UserId),
    CONSTRAINT FK_AIPlans_Upload FOREIGN KEY (AcceleratedInstructionUploadId) REFERENCES dbo.AcceleratedInstructionUploads(AcceleratedInstructionUploadId),
    CONSTRAINT UQ_AIPlans UNIQUE (DistrictId, AcademicYearId, LocalId, SubjectCode),
    CONSTRAINT CK_AIPlans_Hours CHECK (PlannedHours > 0 AND PlannedHours <= 500),
    CONSTRAINT CK_AIPlans_Group CHECK (GroupSize IS NULL OR GroupSize BETWEEN 1 AND 50),
    CONSTRAINT CK_AIPlans_Status CHECK (PlanStatus IN (N'Active', N'Complete', N'Withdrawn')),
    CONSTRAINT CK_AIPlans_Source CHECK (Source IN (N'App', N'Upload'))
);

-- Each tutoring session delivered under a plan (logged in the app or uploaded).
GO
IF OBJECT_ID(N'dbo.AcceleratedInstructionSessions', N'U') IS NULL
CREATE TABLE dbo.AcceleratedInstructionSessions (
    AcceleratedInstructionSessionId INT IDENTITY(1,1) NOT NULL,
    AcceleratedInstructionPlanId INT NOT NULL,
    SessionDate       DATE NOT NULL,
    Minutes           SMALLINT NOT NULL,
    GroupSize         TINYINT NULL,
    TutorName         NVARCHAR(150) NULL,
    Notes             NVARCHAR(500) NULL,
    Source            NVARCHAR(10) NOT NULL CONSTRAINT DF_AISessions_Source DEFAULT N'App',
    AcceleratedInstructionUploadId INT NULL,
    LoggedByUserId    INT NULL,
    IsDeleted         BIT NOT NULL CONSTRAINT DF_AISessions_IsDeleted DEFAULT 0,
    CreatedAt         DATETIME2 NOT NULL CONSTRAINT DF_AISessions_CreatedAt DEFAULT SYSUTCDATETIME(),
    UpdatedAt         DATETIME2 NOT NULL CONSTRAINT DF_AISessions_UpdatedAt DEFAULT SYSUTCDATETIME(),
    CONSTRAINT PK_AcceleratedInstructionSessions PRIMARY KEY (AcceleratedInstructionSessionId),
    CONSTRAINT FK_AISessions_Plan FOREIGN KEY (AcceleratedInstructionPlanId) REFERENCES dbo.AcceleratedInstructionPlans(AcceleratedInstructionPlanId),
    CONSTRAINT FK_AISessions_Upload FOREIGN KEY (AcceleratedInstructionUploadId) REFERENCES dbo.AcceleratedInstructionUploads(AcceleratedInstructionUploadId),
    CONSTRAINT FK_AISessions_User FOREIGN KEY (LoggedByUserId) REFERENCES dbo.Users(UserId),
    CONSTRAINT CK_AISessions_Minutes CHECK (Minutes > 0 AND Minutes <= 600),
    CONSTRAINT CK_AISessions_Group CHECK (GroupSize IS NULL OR GroupSize BETWEEN 1 AND 50),
    CONSTRAINT CK_AISessions_Source CHECK (Source IN (N'App', N'Upload'))
);
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'IX_AISessions_Plan' AND object_id = OBJECT_ID(N'dbo.AcceleratedInstructionSessions'))
CREATE INDEX IX_AISessions_Plan
    ON dbo.AcceleratedInstructionSessions (AcceleratedInstructionPlanId, SessionDate DESC)
    WHERE IsDeleted = 0;
-- Stops the same uploaded session row being added twice.
GO
IF NOT EXISTS (SELECT 1 FROM sys.indexes WHERE name = N'UX_AISessions_UploadedRow' AND object_id = OBJECT_ID(N'dbo.AcceleratedInstructionSessions'))
CREATE UNIQUE INDEX UX_AISessions_UploadedRow
    ON dbo.AcceleratedInstructionSessions (AcceleratedInstructionPlanId, SessionDate, Minutes)
    WHERE Source = N'Upload' AND IsDeleted = 0;

GO
