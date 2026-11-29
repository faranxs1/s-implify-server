package com.simplify.dto.mobility;

import java.util.List;

/** Who moved: the students behind the incoming / outgoing counts. */
public record StudentMovementList(
        StudentQuarterMobilityResponse summary,
        List<Student> incoming,
        List<Student> outgoing,
        List<Student> changedCampus,
        List<Student> startingTestedGrade,
        List<Student> graduated,
        List<Student> noLongerTested) {

    /**
     * One student. {@code campusCode}/{@code gradeCode} are where the student is now (incoming, changed campus)
     * or was last seen (outgoing). {@code otherCampusCode} is the campus before (incoming, changed campus)
     * or after (outgoing) when the student moved within the district.
     */
    public record Student(String localId, String name, String campusCode, String campusName, String gradeCode,
                          String otherCampusCode, String otherCampusName) {
    }
}
