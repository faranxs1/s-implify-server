package com.simplify.dto.mobility;

public class StudentQuarterMobilityResponse {

    private Integer districtId;
    private Integer academicYearId;
    private String campusCode;
    private String currentQuarterCode;
    private String previousQuarterCode;
    private boolean comparisonAvailable;
    /** Distinct students in the current quarter (total). */
    private Long totalStudents;
    /** Distinct students in the previous quarter. Null when comparison is unavailable. */
    private Long previousTotalStudents;
    /** Students in current quarter but not previous. Null when comparison is unavailable. */
    private Long incomingStudents;
    /** Students in previous quarter but not current. Null when comparison is unavailable. */
    private Long outgoingStudents;
    /** Students present in both quarters. Null when comparison is unavailable. */
    private Long retainedStudents;
    /** incoming − outgoing. Null when comparison is unavailable. */
    private Long netChange;

    // ---- Added for the movement lists and the year-to-year comparison ----
    private String currentQuarterName;
    private String previousQuarterName;
    /** Year of the quarter compared against (differs from academicYearId for a year's first quarter). */
    private Integer previousAcademicYearId;
    private String previousYearLabel;
    /** True when the first quarter of a year is compared with the last quarter of the year before. */
    private boolean crossYear;
    /** Year-to-year only: new IDs in grade 3, the first tested grade. Not counted as incoming. */
    private Long startingTestedGrade;
    /** Year-to-year only: last year's grade 12 students who are gone. Not counted as outgoing. */
    private Long graduated;
    /** Year-to-year only: last year's grade 9–11 students with no tested course now. Not counted as outgoing. */
    private Long noLongerTested;
    /** Students in both quarters at a different campus (district view). */
    private Long changedCampus;


    public Integer getDistrictId() {
        return districtId;
    }

    public void setDistrictId(Integer districtId) {
        this.districtId = districtId;
    }

    public Integer getAcademicYearId() {
        return academicYearId;
    }

    public void setAcademicYearId(Integer academicYearId) {
        this.academicYearId = academicYearId;
    }

    public String getCampusCode() {
        return campusCode;
    }

    public void setCampusCode(String campusCode) {
        this.campusCode = campusCode;
    }

    public String getCurrentQuarterCode() {
        return currentQuarterCode;
    }

    public void setCurrentQuarterCode(String currentQuarterCode) {
        this.currentQuarterCode = currentQuarterCode;
    }

    public String getPreviousQuarterCode() {
        return previousQuarterCode;
    }

    public void setPreviousQuarterCode(String previousQuarterCode) {
        this.previousQuarterCode = previousQuarterCode;
    }

    public boolean isComparisonAvailable() {
        return comparisonAvailable;
    }

    public void setComparisonAvailable(boolean comparisonAvailable) {
        this.comparisonAvailable = comparisonAvailable;
    }

    public Long getTotalStudents() {
        return totalStudents;
    }

    public void setTotalStudents(Long totalStudents) {
        this.totalStudents = totalStudents;
    }

    public Long getPreviousTotalStudents() {
        return previousTotalStudents;
    }

    public void setPreviousTotalStudents(Long previousTotalStudents) {
        this.previousTotalStudents = previousTotalStudents;
    }

    public Long getIncomingStudents() {
        return incomingStudents;
    }

    public void setIncomingStudents(Long incomingStudents) {
        this.incomingStudents = incomingStudents;
    }

    public Long getOutgoingStudents() {
        return outgoingStudents;
    }

    public void setOutgoingStudents(Long outgoingStudents) {
        this.outgoingStudents = outgoingStudents;
    }

    public Long getRetainedStudents() {
        return retainedStudents;
    }

    public void setRetainedStudents(Long retainedStudents) {
        this.retainedStudents = retainedStudents;
    }

    public Long getNetChange() {
        return netChange;
    }

    public void setNetChange(Long netChange) {
        this.netChange = netChange;
    }

    public String getCurrentQuarterName() {
        return currentQuarterName;
    }

    public void setCurrentQuarterName(String currentQuarterName) {
        this.currentQuarterName = currentQuarterName;
    }

    public String getPreviousQuarterName() {
        return previousQuarterName;
    }

    public void setPreviousQuarterName(String previousQuarterName) {
        this.previousQuarterName = previousQuarterName;
    }

    public Integer getPreviousAcademicYearId() {
        return previousAcademicYearId;
    }

    public void setPreviousAcademicYearId(Integer previousAcademicYearId) {
        this.previousAcademicYearId = previousAcademicYearId;
    }

    public String getPreviousYearLabel() {
        return previousYearLabel;
    }

    public void setPreviousYearLabel(String previousYearLabel) {
        this.previousYearLabel = previousYearLabel;
    }

    public boolean isCrossYear() {
        return crossYear;
    }

    public void setCrossYear(boolean crossYear) {
        this.crossYear = crossYear;
    }

    public Long getStartingTestedGrade() {
        return startingTestedGrade;
    }

    public void setStartingTestedGrade(Long startingTestedGrade) {
        this.startingTestedGrade = startingTestedGrade;
    }

    public Long getGraduated() {
        return graduated;
    }

    public void setGraduated(Long graduated) {
        this.graduated = graduated;
    }

    public Long getNoLongerTested() {
        return noLongerTested;
    }

    public void setNoLongerTested(Long noLongerTested) {
        this.noLongerTested = noLongerTested;
    }

    public Long getChangedCampus() {
        return changedCampus;
    }

    public void setChangedCampus(Long changedCampus) {
        this.changedCampus = changedCampus;
    }
}
