package org.hibernate.temporal.audit.collection;

import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.MapKeyJoinColumn;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.SequenceGenerator;

import org.hibernate.annotations.AnyDiscriminatorValue;
import org.hibernate.annotations.AnyKeyJavaClass;
import org.hibernate.annotations.Audited;
import org.hibernate.annotations.CollectionId;
import org.hibernate.annotations.CollectionIdJdbcTypeCode;
import org.hibernate.annotations.ManyToAny;
import org.hibernate.audit.AuditLogFactory;
import org.hibernate.audit.DefaultChangelog;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.dialect.function.spi.WindowFunctionSupport.Feature.PARTITION_BY;
import static org.junit.jupiter.api.Assertions.assertEquals;

/// Tests that members of an audited collection are recognized when several
/// flushes in one transaction see different instances of the same entity.
@AuditedTest
@DomainModel(annotatedClasses = {
		AuditCollectionMultipleFlushTest.Student.class,
		AuditCollectionMultipleFlushTest.Course.class,
		AuditCollectionMultipleFlushTest.Grade.class,
		AuditCollectionMultipleFlushTest.Note.class,
		AuditCollectionMultipleFlushTest.Essay.class,
		AuditCollectionMultipleFlushTest.Badge.class,
		DefaultChangelog.class
})
@SessionFactory(useCollectingStatementObserver = true)
class AuditCollectionMultipleFlushTest {
	private static final List<String> COURSE_TABLES = List.of(
			"student_courses_AUD",
			"student_electives_AUD",
			"student_enrollments_AUD",
			"student_requests_AUD",
			"student_subjects_AUD",
			"student_ratings_AUD",
			"FlushStudent_FlushGrade_AUD"
	);
	private static final List<String> CHILD_TABLES =
			List.of( "FlushStudent_FlushNote_AUD", "FlushStudent_FlushEssay_AUD", "FlushStudent_FlushBadge_AUD" );

	private Object created;

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		created = scope.fromTransaction( session -> {
			for ( int id = 1; id <= 3; id++ ) {
				session.persist( new Course( id ) );
			}
			var student = new Student();
			student.id = 1;
			session.persist( student );
			addMembers( session, student, 1 );
			return session.getCurrentChangesetIdentifier();
		} );
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void clearSessionBetweenFlushes(SessionFactoryScope scope) {
		var changed = scope.fromTransaction( session -> {
			addMembers( session, session.find( Student.class, 1 ), 2 );
			session.flush();
			session.clear();
			addMembers( session, session.find( Student.class, 1 ), 3 );
			return session.getCurrentChangesetIdentifier();
		} );
		assertMembers( scope, created, 1 );
		assertMembers( scope, changed, 1, 2, 3 );
		// One row for each addition, and none for the member which did not change.
		assertRowCounts( scope, COURSE_TABLES, 3 );
		assertRowCounts( scope, CHILD_TABLES, 3 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void recreateOrphansWithSameIds(SessionFactoryScope scope) {
		var changed = scope.fromTransaction( session -> {
			var student = session.find( Student.class, 1 );
			student.notes.clear();
			student.essays.clear();
			student.badges.clear();
			session.flush();
			addChildren( student, 1 );
			addChildren( student, 2 );
			return session.getCurrentChangesetIdentifier();
		} );
		assertChildren( scope, created, 1 );
		assertChildren( scope, changed, 1, 2 );
		assertRowCounts( scope, CHILD_TABLES, 2 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21560")
	void cancelledSetChange(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var courses = session.find( Student.class, 1 ).courses;
			final var course = session.find( Course.class, 2 );
			courses.add( course );
			courses.remove( course );
		} );
		try ( var log = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			assertEquals( List.of( created ), log.getChangesets( Student.class, 1 ) );
		}
		assertRowCounts( scope, List.of( "REVINFO", "student_courses_AUD" ), 1 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21560")
	void cancelledInsertCreatesNoChangeset(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var student = new Student();
			student.id = 2;
			student.courses.add( session.find( Course.class, 2 ) );
			session.persist( student );
			session.flush();
			session.remove( student );
		} );
		assertRowCounts( scope, List.of( "REVINFO", "FlushStudent_AUD", "student_courses_AUD" ), 1 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void replaceIdentifiedElement(SessionFactoryScope scope) {
		final var changed = scope.fromTransaction( session -> {
			session.find( Student.class, 1 ).electives.set( 0, session.find( Course.class, 2 ) );
			return session.getCurrentChangesetIdentifier();
		} );
		scope.inSession( session -> assertEquals( List.of( 0, 2 ), session.createNativeQuery(
				"select REVTYPE from student_electives_AUD where REV = :rev order by REVTYPE",
				Integer.class
		).setParameter( "rev", changed ).getResultList() ) );
		try ( var log = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			assertEquals( List.of( 1 ), ids( log.find( Student.class, 1, created ).electives ) );
			assertEquals( List.of( 2 ), ids( log.find( Student.class, 1, changed ).electives ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void repeatedBagElement(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var requests = session.find( Student.class, 1 ).requests;
			final var course = session.find( Course.class, 2 );
			for ( int i = 0; i < 100; i++ ) {
				requests.add( new Enrollment( course ) );
			}
		} );
		final var observer = scope.getCollectingStatementObserver();
		observer.clear();
		final var changed = scope.fromTransaction( session -> {
			final var requests = session.find( Student.class, 1 ).requests;
			requests.remove( new Enrollment( session.find( Course.class, 2 ) ) );
			return session.getCurrentChangesetIdentifier();
		} );
		// Check the SQL shape instead of relying on the speed of the test database.
		if ( scope.getSessionFactory().getJdbcServices().getDialect().getWindowFunctionSupport().supports( PARTITION_BY ) ) {
			observer.assertQueries().map( sql -> sql.toLowerCase( Locale.ROOT ) )
					.filteredOn( sql -> sql.startsWith( "insert into student_requests_aud" ) )
					.singleElement().asString().contains( "partition by" );
		}
		try ( var log = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			final var requests = log.find( Student.class, 1, changed ).requests;
			assertThat( requests ).hasSize( 100 );
			assertThat( requests ).filteredOn( request -> request.course.id == 2 ).hasSize( 99 );
		}
		assertRowCounts( scope, List.of( "student_requests_AUD" ), 300 );
	}

	private static void addMembers(SessionImplementor session, Student student, int id) {
		var course = session.find( Course.class, id );
		student.courses.add( course );
		student.electives.add( course );
		student.enrollments.add( new Enrollment( course ) );
		student.requests.add( new Enrollment( course ) );
		student.subjects.add( course );
		student.ratings.put( course, id );
		var grade = new Grade();
		grade.id = id;
		student.grades.put( course, grade );
		addChildren( student, id );
	}

	private static void addChildren(Student student, int id) {
		student.notes.put( "note" + id, new Note( id ) );
		student.essays.add( new Essay( id ) );
		student.badges.add( new Badge( id ) );
	}

	private static void assertMembers(SessionFactoryScope scope, Object changeset, Integer... ids) {
		try ( var session = scope.getSessionFactory().withOptions().atChangeset( changeset ).openSession() ) {
			var student = session.find( Student.class, 1 );
			assertThat( ids( student.courses ) ).containsExactlyInAnyOrder( ids );
			assertThat( ids( student.electives ) ).containsExactlyInAnyOrder( ids );
			assertThat( student.enrollments )
					.extracting( entry -> entry.course().id )
					.containsExactlyInAnyOrder( ids );
			assertThat( student.requests )
					.extracting( entry -> entry.course().id )
					.containsExactlyInAnyOrder( ids );
			assertThat( student.subjects )
					.extracting( subject -> ( (Course) subject ).id )
					.containsExactlyInAnyOrder( ids );
			assertThat( ids( student.ratings.keySet() ) ).containsExactlyInAnyOrder( ids );
			student.ratings.forEach( (course, rating) -> assertEquals( course.id, rating ) );
			assertThat( ids( student.grades.keySet() ) ).containsExactlyInAnyOrder( ids );
			student.grades.forEach( (course, grade) -> assertEquals( course.id, grade.id ) );
		}
		assertChildren( scope, changeset, ids );
	}

	private static void assertChildren(SessionFactoryScope scope, Object changeset, Integer... ids) {
		try ( var session = scope.getSessionFactory().withOptions().atChangeset( changeset ).openSession() ) {
			var student = session.find( Student.class, 1 );
			assertThat( student.notes ).hasSize( ids.length );
			student.notes.forEach( (key, note) -> assertEquals( "note" + note.id, key ) );
			assertThat( ids( student.notes.values() ) ).containsExactlyInAnyOrder( ids );
			assertThat( ids( student.essays ) ).containsExactly( ids );
			assertThat( ids( student.badges ) ).containsExactlyInAnyOrder( ids );
		}
	}

	private static List<Integer> ids(Collection<? extends Identified> members) {
		return members.stream().map( member -> member.id ).toList();
	}

	private static void assertRowCounts(SessionFactoryScope scope, List<String> tables, long expected) {
		scope.inSession( session -> {
			for ( var table : tables ) {
				assertEquals( expected, session.createNativeQuery(
						"select count(*) from " + table,
						Long.class
				).getSingleResult(), table );
			}
		} );
	}

	@MappedSuperclass
	static abstract class Identified {
		@Id
		int id;
	}

	@Audited
	@Entity(name = "FlushStudent")
	@SequenceGenerator(name = "elective_ids", sequenceName = "elective_ids")
	static class Student {
		@Id
		int id;

		@ManyToMany
		@JoinTable(name = "student_courses")
		Set<Course> courses = new HashSet<>();

		@ManyToMany
		@JoinTable(name = "student_electives")
		@CollectionId(column = @Column(name = "elective_id"), generator = "elective_ids")
		@CollectionIdJdbcTypeCode(Types.BIGINT)
		List<Course> electives = new ArrayList<>();

		@ElementCollection
		@CollectionTable(name = "student_enrollments")
		Set<Enrollment> enrollments = new HashSet<>();

		@ElementCollection
		@CollectionTable(name = "student_requests")
		List<Enrollment> requests = new ArrayList<>();

		@ManyToAny
		@AnyDiscriminatorValue(discriminator = "C", entity = Course.class)
		@AnyKeyJavaClass(Integer.class)
		@Column(name = "subject_type", nullable = false)
		@JoinTable(
				name = "student_subjects",
				joinColumns = @JoinColumn(name = "student_id", nullable = false),
				inverseJoinColumns = @JoinColumn(name = "subject_id", nullable = false)
		)
		Set<Object> subjects = new HashSet<>();

		@ElementCollection
		@CollectionTable(name = "student_ratings")
		@MapKeyJoinColumn(name = "course_id")
		Map<Course, Integer> ratings = new HashMap<>();

		@OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
		@JoinColumn(name = "student_id", nullable = false)
		@MapKeyJoinColumn(name = "course_id", nullable = true)
		Map<Course, Grade> grades = new HashMap<>();

		@OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
		@JoinColumn(name = "student_id", nullable = false)
		@MapKeyColumn(name = "note_key")
		Map<String, Note> notes = new HashMap<>();

		@OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
		@JoinColumn(name = "student_id", nullable = false)
		@OrderColumn(name = "essay_index")
		List<Essay> essays = new ArrayList<>();

		@OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
		@JoinColumn(name = "student_id", nullable = false)
		Set<Badge> badges = new HashSet<>();
	}

	@Embeddable
	record Enrollment(@ManyToOne(optional = false) @JoinColumn(name = "course_id", nullable = false) Course course) {
	}

	@Audited
	@Entity(name = "FlushGrade")
	static class Grade extends Identified {
	}

	@Audited
	@Entity(name = "FlushCourse")
	static class Course extends Identified {
		Course() {
		}

		Course(int id) {
			this.id = id;
		}
	}

	@Audited
	@Entity(name = "FlushNote")
	static class Note extends Identified {
		Note() {
		}

		Note(int id) {
			this.id = id;
		}
	}

	@Audited
	@Entity(name = "FlushEssay")
	static class Essay extends Identified {
		Essay() {
		}

		Essay(int id) {
			this.id = id;
		}
	}

	@Audited
	@Entity(name = "FlushBadge")
	static class Badge extends Identified {
		Badge() {
		}

		Badge(int id) {
			this.id = id;
		}
	}
}
