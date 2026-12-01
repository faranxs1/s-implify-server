-- T-TESS rubric (per district) and assessments entered in S-implify.
-- Safe to run more than once. The server also creates these tables on startup if they are missing
-- (TtessSchema), so this file is for review and for production change control.

IF OBJECT_ID(N'dbo.TtessDomains', N'U') IS NULL
CREATE TABLE dbo.TtessDomains (
    TtessDomainId   INT IDENTITY(1,1) PRIMARY KEY,
    DistrictId      INT NOT NULL,
    DomainNumber    INT NOT NULL,
    DomainName      NVARCHAR(200) NOT NULL,
    CreatedAt       DATETIME2 NOT NULL DEFAULT SYSUTCDATETIME(),
    UpdatedAt       DATETIME2 NOT NULL DEFAULT SYSUTCDATETIME(),
    UpdatedBy       NVARCHAR(100) NULL,
    CONSTRAINT UQ_TtessDomains UNIQUE (DistrictId, DomainNumber)
);

IF OBJECT_ID(N'dbo.TtessQuestions', N'U') IS NULL
CREATE TABLE dbo.TtessQuestions (
    TtessQuestionId INT IDENTITY(1,1) PRIMARY KEY,
    DistrictId      INT NOT NULL,
    DomainNumber    INT NOT NULL,
    QuestionCode    NVARCHAR(20) NOT NULL,
    QuestionText    NVARCHAR(300) NOT NULL,
    Description     NVARCHAR(1000) NULL,
    SortOrder       INT NOT NULL DEFAULT 0,
    IsActive        BIT NOT NULL DEFAULT 1,
    CreatedAt       DATETIME2 NOT NULL DEFAULT SYSUTCDATETIME(),
    UpdatedAt       DATETIME2 NOT NULL DEFAULT SYSUTCDATETIME(),
    UpdatedBy       NVARCHAR(100) NULL
);

IF OBJECT_ID(N'dbo.TtessRatingOptions', N'U') IS NULL
CREATE TABLE dbo.TtessRatingOptions (
    TtessRatingOptionId INT IDENTITY(1,1) PRIMARY KEY,
    DistrictId      INT NOT NULL,
    Points          INT NOT NULL,
    Label           NVARCHAR(100) NOT NULL,
    UpdatedAt       DATETIME2 NOT NULL DEFAULT SYSUTCDATETIME(),
    UpdatedBy       NVARCHAR(100) NULL,
    CONSTRAINT UQ_TtessRatingOptions UNIQUE (DistrictId, Points)
);

IF OBJECT_ID(N'dbo.TtessAssessments', N'U') IS NULL
CREATE TABLE dbo.TtessAssessments (
    TtessAssessmentId INT IDENTITY(1,1) PRIMARY KEY,
    DistrictId      INT NOT NULL,
    AcademicYearId  INT NULL,
    CampusCode      NVARCHAR(50) NULL,
    TeacherId       INT NULL,
    TeacherIdExternal NVARCHAR(50) NULL,
    TeacherName     NVARCHAR(200) NOT NULL,
    ObservationType NVARCHAR(50) NOT NULL,
    ObservationDate DATE NOT NULL,
    EvaluatorName   NVARCHAR(200) NOT NULL,
    OverallComments NVARCHAR(MAX) NULL,
    RatedCount      INT NOT NULL,
    AveragePoints   DECIMAL(5,2) NULL,
    ScorePercent    DECIMAL(5,2) NULL,
    CreatedAt       DATETIME2 NOT NULL DEFAULT SYSUTCDATETIME(),
    CreatedBy       NVARCHAR(100) NULL
);

IF OBJECT_ID(N'dbo.TtessAssessmentRatings', N'U') IS NULL
CREATE TABLE dbo.TtessAssessmentRatings (
    TtessAssessmentRatingId INT IDENTITY(1,1) PRIMARY KEY,
    TtessAssessmentId INT NOT NULL,
    TtessQuestionId INT NULL,
    DomainNumber    INT NOT NULL,
    QuestionCode    NVARCHAR(20) NOT NULL,
    QuestionText    NVARCHAR(300) NOT NULL,
    Points          INT NOT NULL,
    Label           NVARCHAR(100) NULL
);

IF OBJECT_ID(N'dbo.TtessAssessmentNotes', N'U') IS NULL
CREATE TABLE dbo.TtessAssessmentNotes (
    TtessAssessmentNoteId INT IDENTITY(1,1) PRIMARY KEY,
    TtessAssessmentId INT NOT NULL,
    DomainNumber    INT NOT NULL,
    Evidence        NVARCHAR(MAX) NOT NULL
);

IF COL_LENGTH(N'dbo.TtessAssessments', N'LinkedRecordId') IS NULL
ALTER TABLE dbo.TtessAssessments ADD LinkedRecordId INT NULL, LinkedSlot NVARCHAR(40) NULL;
