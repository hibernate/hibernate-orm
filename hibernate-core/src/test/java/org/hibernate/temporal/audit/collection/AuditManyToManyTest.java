package org.hibernate.temporal.audit.collection;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.MapKey;
import org.hibernate.annotations.Audited;
import org.hibernate.audit.AuditLog;
import org.hibernate.audit.AuditLogFactory;
import org.hibernate.audit.ModificationType;
import org.hibernate.cfg.StateManagementSettings;
import org.hibernate.Hibernate;
import org.hibernate.SharedSessionContract;
import org.hibernate.temporal.spi.ChangesetIdentifierSupplier;
import org.hibernate.testing.orm.junit.AfterClassTemplate;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.BeforeClassTemplate;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;

/**
 * Tests unidirectional @ManyToMany auditing (join table).
 */
@AuditedTest
@SessionFactory
@DomainModel(annotatedClasses = {
		AuditManyToManyTest.Student.class,
		AuditManyToManyTest.Course.class
})
@ServiceRegistry(settings = @Setting(name = StateManagementSettings.CHANGESET_ID_SUPPLIER,
		value = "org.hibernate.temporal.audit.collection.AuditManyToManyTest$TxIdSupplier"))
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AuditManyToManyTest {
	private static int currentTxId;

	public static class TxIdSupplier implements ChangesetIdentifierSupplier<Integer> {
		@Override
		public Integer generateIdentifier(SharedSessionContract session) {
			return ++currentTxId;
		}
	}

	// Shared lifecycle: Student(1) + courses, add/remove/delete
	private int revCreate;  // Student(1) + Course(1, "Math")
	private int revAdd;     // add Course(2, "Physics")
	private int revDrop;    // drop Course(1)
	private int revDelete;  // delete Student(1)

	// Recreate scenario (IDs 10-19)
	private int revRecCreate;  // Student(10) + Course(10)+Course(11)
	private int revRecReplace; // clear, re-add Course(11) + new Course(12)

	private int revDuplicate;
	private int revRemoveOne;
	private int revByName;
	private int revAlgebra;
	private int revGeometry;
	private int revDropByName;

	@BeforeClassTemplate
	void initData(SessionFactoryScope scope) {
		currentTxId = 0;
		final var sf = scope.getSessionFactory();

		// --- Shared lifecycle ---

		// Rev 1: student enrolled in one course
		sf.inTransaction( session -> {
			var course = new Course( 1L, "Math" );
			session.persist( course );
			var student = new Student( 1L, "Alice" );
			student.courses.add( course );
			session.persist( student );
		} );
		revCreate = currentTxId;

		// Rev 2: enroll in second course
		sf.inTransaction( session -> {
			var course = new Course( 2L, "Physics" );
			session.persist( course );
			var student = session.find( Student.class, 1L );
			student.courses.add( course );
		} );
		revAdd = currentTxId;

		// Rev 3: drop first course
		sf.inTransaction( session -> {
			var student = session.find( Student.class, 1L );
			student.courses.removeIf( c -> c.id == 1L );
		} );
		revDrop = currentTxId;

		// Rev 4: delete student (bulk removal of collection)
		sf.inTransaction( session -> {
			var student = session.find( Student.class, 1L );
			session.remove( student );
		} );
		revDelete = currentTxId;

		// --- Recreate scenario ---

		// Rev 5: student enrolled in Math + Physics
		sf.inTransaction( session -> {
			var c1 = new Course( 10L, "Rec Math" );
			var c2 = new Course( 11L, "Rec Physics" );
			session.persist( c1 );
			session.persist( c2 );
			var student = new Student( 10L, "Rec Alice" );
			student.courses.add( c1 );
			student.courses.add( c2 );
			session.persist( student );
		} );
		revRecCreate = currentTxId;

		// Rev 6: recreate: clear and re-add only Physics + new Chemistry
		sf.inTransaction( session -> {
			var c3 = new Course( 12L, "Rec Chemistry" );
			session.persist( c3 );
			var student = session.find( Student.class, 10L );
			student.courses.clear();
			student.courses.add( session.find( Course.class, 11L ) );
			student.courses.add( c3 );
		} );
		revRecReplace = currentTxId;

		// One course version starts during the enrollment, another starts after it ends.
		sf.inTransaction( session -> {
			var course = new Course( 60L, "Original" );
			session.persist( course );
			var student = new Student( 60L, "Charlie" );
			student.courses.add( course );
			session.persist( student );
		} );
		sf.inTransaction( session -> session.find( Course.class, 60L ).name = "During enrollment" );
		sf.inTransaction( session -> session.find( Student.class, 60L ).courses.clear() );
		sf.inTransaction( session -> session.find( Course.class, 60L ).name = "After withdrawal" );

		sf.inTransaction( session -> {
			var student = new Student( 70L, "Eve" );
			var course = session.find( Course.class, 10L );
			student.courses.add( course );
			student.courses.add( course );
			session.persist( student );
		} );
		revDuplicate = currentTxId;
		sf.inTransaction( session -> session.find( Student.class, 70L ).courses.remove( 0 ) );
		revRemoveOne = currentTxId;

		sf.inTransaction( session -> {
			var student = new Student( 80L, "Dana" );
			var math = new Course( 80L, "Math" );
			session.persist( math );
			var physics = session.find( Course.class, 2L );
			student.coursesByName.put( math.name, math );
			student.coursesByName.put( physics.name, physics );
			session.persist( student );
		} );
		revByName = currentTxId;
		sf.inTransaction( session -> session.find( Course.class, 80L ).name = "Algebra" );
		revAlgebra = currentTxId;
		sf.inTransaction( session -> session.find( Course.class, 80L ).name = "Geometry" );
		revGeometry = currentTxId;
		sf.inTransaction( session -> session.find( Student.class, 80L ).coursesByName.remove( "Geometry" ) );
		revDropByName = currentTxId;
	}

	@AfterClassTemplate
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21317")
	void duplicateCourses(SessionFactoryScope scope) {
		final var factory = scope.getSessionFactory();
		try ( var session = factory.withOptions().atChangeset( revDuplicate ).openSession() ) {
			assertEquals( 2, session.find( Student.class, 70L ).courses.size() );
		}
		try ( var session = factory.withOptions().atChangeset( revRemoveOne ).openSession() ) {
			assertEquals( 1, session.find( Student.class, 70L ).courses.size() );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21559")
	void mapKeyFromCourseName(SessionFactoryScope scope) {
		try ( var auditLog = AuditLogFactory.create( scope.getSessionFactory() ) ) {
			assertEquals( List.of( revByName, revDropByName ), auditLog.getChangesets( Student.class, 80L ) );
			assertCourseNames( scope, auditLog, revByName, "Math", "Physics" );
			assertCourseNames( scope, auditLog, revAlgebra, "Algebra", "Physics" );
			assertCourseNames( scope, auditLog, revGeometry, "Geometry", "Physics" );
			assertCourseNames( scope, auditLog, revDropByName, "Physics" );
		}
	}

	private static void assertCourseNames(SessionFactoryScope scope, AuditLog auditLog, int revision, String... names) {
		var expected = Set.of( names );
		try ( var session = scope.getSessionFactory().withOptions().atChangeset( revision ).openSession() ) {
			assertEquals( expected, session.find( Student.class, 80L ).coursesByName.keySet() );
		}
		assertEquals( expected, auditLog.find( Student.class, 80L, revision ).coursesByName.keySet() );
	}

	// --- Write side verification ---

	@Test
	@Order(1)
	void testWriteSide(SessionFactoryScope scope) {
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			// Student: ADD + 2 collection changes + DEL = 4 revisions
			assertEquals( 4, auditLog.getChangesets( Student.class, 1L ).size(),
					"Student should have 4 revisions (ADD + 2 collection changes + DEL)" );
			assertEquals( 1, auditLog.getChangesets( Course.class, 1L ).size() );
			assertEquals( 1, auditLog.getChangesets( Course.class, 2L ).size() );
		}
	}

	// --- Point-in-time reads ---

	@Test
	@Order(2)
	void testPointInTimeRead(SessionFactoryScope scope) {
		final var sf = scope.getSessionFactory();

		// At revCreate: 1 course
		try (var s = sf.withOptions().atChangeset( revCreate ).openSession()) {
			var student = s.find( Student.class, 1L );
			assertNotNull( student );
			assertEquals( 1, student.courses.size(), "At revCreate, student should have 1 course" );
			assertEquals( "Math", student.courses.get( 0 ).name );
		}

		// At revAdd: 2 courses
		try (var s = sf.withOptions().atChangeset( revAdd ).openSession()) {
			var student = s.find( Student.class, 1L );
			assertNotNull( student );
			assertEquals( 2, student.courses.size(), "At revAdd, student should have 2 courses" );
		}

		// At revDrop: 1 course (Physics only)
		try (var s = sf.withOptions().atChangeset( revDrop ).openSession()) {
			var student = s.find( Student.class, 1L );
			assertNotNull( student );
			assertEquals( 1, student.courses.size(), "At revDrop, student should have 1 course" );
			assertEquals( "Physics", student.courses.get( 0 ).name );
		}
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void testLeftJoinAtChangeset(SessionFactoryScope scope) {
		try (var session = scope.getSessionFactory().withOptions().atChangeset( revDrop ).openSession()) {
			assertEquals( List.of( 2L ), session.createSelectionQuery(
					"select c.id from Student s left join s.courses c where s.id = 1", Long.class )
					.getResultList() );
			assertEquals( List.of( "Physics" ), session.createSelectionQuery(
					"select c.name from Student s left join s.courses c where s.id = 1", String.class )
					.getResultList() );
		}
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void testRightJoinAtOwnerRevision(SessionFactoryScope scope) {
		try (var session = scope.getSessionFactory().withOptions().atChangeset( AuditLog.ALL_CHANGESETS ).openSession()) {
			assertEquals( List.of( "Math" ), session.createSelectionQuery(
					"select c.name from Student s right join s.courses c where s.id = 1 and changesetId(s) = :revision",
					String.class ).setParameter( "revision", revCreate ).list() );
		}
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsAtChangesetJoin.class)
	void testAuditColumnsOfJoinedCourse(SessionFactoryScope scope) {
		// The course predates both this student and the membership row.
		scope.inTransaction( session -> {
			var student = new Student( 30L, "Bob" );
			student.courses.add( session.find( Course.class, 1L ) );
			session.persist( student );
		} );
		try (var session = scope.getSessionFactory().withOptions().atChangeset( AuditLog.ALL_CHANGESETS ).openSession()) {
			assertEquals( List.of( revCreate ), session.createSelectionQuery(
					"select changesetId(c) from Student s join s.courses c where s.id = 30 and modificationType(c) = :type",
					Integer.class ).setParameter( "type", ModificationType.ADD ).list() );
		}
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void testRightJoinExcludesDeletedMembership(SessionFactoryScope scope) {
		assertNoDeletedMembership( scope, "right" );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsFullJoin.class)
	void testFullJoinExcludesDeletedMembership(SessionFactoryScope scope) {
		assertNoDeletedMembership( scope, "full" );
	}

	private static void assertNoDeletedMembership(SessionFactoryScope scope, String joinType) {
		try (var session = scope.getSessionFactory().withOptions().atChangeset( AuditLog.ALL_CHANGESETS ).openSession()) {
			// The right operand contains only versions that coexisted with the membership.
			// No student revision falls during the second course version, so it survives with a null owner.
			assertEquals( List.of( "During enrollment" ), session.createSelectionQuery(
					"select c.name from Student s " + joinType + " join s.courses c where s.id is null and c.id = 60",
					String.class ).list() );
			// The Math membership was removed at revDrop. Its deletion row must not survive as an orphan.
			assertEquals( List.of(), session.createSelectionQuery(
					"select c.id from Student s " + joinType + " join s.courses c where s.id is null and c.id = 1",
					Long.class ).list() );
		}
	}

	@Test
	void testSizeAtEachChangeset(SessionFactoryScope scope) {
		try (var session = scope.getSessionFactory().withOptions().atChangeset( AuditLog.ALL_CHANGESETS ).openSession()) {
			final var revisions = session.createSelectionQuery(
					"select s, size(s.courses) from Student s where s.id = 1 order by changesetId(s)", Object[].class )
					.getResultList();
			assertEquals( 4, revisions.size() );
			for ( var revision : revisions ) {
				final var student = (Student) revision[0];
				assertEquals( revision[1], Hibernate.size( student.courses ) );
				Hibernate.initialize( student.courses );
				assertEquals( revision[1], student.courses.size() );
			}
			assertEquals( List.of( 2, 2 ), session.createSelectionQuery(
					"select size(s.courses) from Student s where s.id = 10", Integer.class ).getResultList() );
		}
	}

	// --- getHistory ---

	@Test
	@Order(3)
	void testGetHistory(SessionFactoryScope scope) {
		try (var auditLog = AuditLogFactory.create( scope.getSessionFactory() )) {
			var history = auditLog.getHistory( Student.class, 1L );
			assertEquals( 4, history.size(), "Student has ADD + 2 collection changes + DEL" );
			assertEquals( "Alice", history.get( 0 ).entity().name );
		}
	}

	// --- Recreate scenario ---

	@Test
	@Order(4)
	void testPointInTimeReadAfterRecreate(SessionFactoryScope scope) {
		final var sf = scope.getSessionFactory();

		// Student: ADD + recreate = 2 revisions (not more)
		try (var auditLog = AuditLogFactory.create( sf )) {
			assertEquals( 2, auditLog.getChangesets( Student.class, 10L ).size(),
					"Student should have exactly 2 revisions (ADD + recreate)" );
		}

		// At revRecCreate: 2 courses (Math + Physics)
		try (var s = sf.withOptions().atChangeset( revRecCreate ).openSession()) {
			var student = s.find( Student.class, 10L );
			assertNotNull( student );
			assertEquals( 2, student.courses.size(), "At revRecCreate, student should have 2 courses" );
		}

		// At revRecReplace: 2 courses (Physics + Chemistry, Math dropped)
		try (var s = sf.withOptions().atChangeset( revRecReplace ).openSession()) {
			var student = s.find( Student.class, 10L );
			assertNotNull( student );
			assertEquals( 2, student.courses.size(), "At revRecReplace, student should have 2 courses" );
			var names = student.courses.stream().map( c -> c.name ).sorted().toList();
			assertEquals( List.of( "Rec Chemistry", "Rec Physics" ), names );
		}
	}

	// --- ALL_REVISIONS collection isolation ---

	@Test
	@Order(5)
	void testCollectionRevisionIsolation(SessionFactoryScope scope) {
		final var sf = scope.getSessionFactory();
		try (var s = sf.withOptions().atChangeset( AuditLog.ALL_CHANGESETS ).openSession()) {
			var students = s.createSelectionQuery( "from Student where id = :id", Student.class )
					.setParameter( "id", 1L )
					.getResultList();
			// revCreate(1 course) + revAdd(2 courses) + revDrop(1 course) + revDelete(DEL) = 4 revisions
			assertEquals( 4, students.size(), "Expected 4 revisions including DEL" );

			// Find revisions with different collection sizes
			Student studentWith2 = null;
			Student studentWith1 = null;
			for ( var st : students ) {
				int size = st.courses.size();
				if ( size == 2 && studentWith2 == null ) {
					studentWith2 = st;
				}
				else if ( size == 1 && studentWith1 == null ) {
					studentWith1 = st;
				}
			}
			assertNotNull( studentWith2, "Should find a revision with 2 courses" );
			assertNotNull( studentWith1, "Should find a revision with 1 course" );

			// Collections must be distinct instances across revisions
			assertNotSame( studentWith1.courses, studentWith2.courses,
					"Collections at different revisions must not be the same instance" );

			// Verify contents
			assertEquals( 2, studentWith2.courses.size() );
			assertEquals( 1, studentWith1.courses.size() );
		}
	}

	@Test
	@Order(6)
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsNestedJoinGroups.class)
	void testJoinFetchedCollectionRevisionIsolation(SessionFactoryScope scope) {
		final var sf = scope.getSessionFactory();
		final List<Integer> lazySizes;
		try (var s = sf.withOptions().atChangeset( AuditLog.ALL_CHANGESETS ).openSession()) {
			lazySizes = s.createSelectionQuery( "from Student s where s.id = :id order by changesetId(s)", Student.class )
					.setParameter( "id", 1L )
					.getResultList()
					.stream().map( st -> st.courses.size() ).toList();
		}
		try (var s = sf.withOptions().atChangeset( AuditLog.ALL_CHANGESETS ).openSession()) {
			// each revision fetches the collection as of that revision, like the lazy load
			var students = s.createSelectionQuery(
							"from Student s left join fetch s.courses where s.id = :id order by changesetId(s)",
							Student.class )
					.setParameter( "id", 1L )
					.getResultList();
			assertEquals( 4, students.size(), "Expected 4 revisions including DEL" );
			final var fetchedSizes = students.stream().map( st -> st.courses.size() ).toList();
			assertEquals( List.of( 1, 2, 1 ), fetchedSizes.subList( 0, 3 ) );
			assertEquals( lazySizes, fetchedSizes );
		}
	}

	// ---- Entity classes ----

	@Audited
	@Entity(name = "Student")
	static class Student {
		@Id
		long id;
		String name;
		@ManyToMany
		List<Course> courses = new ArrayList<>();
		@ManyToMany
		@JoinTable(name = "courses_by_name")
		@MapKey(name = "name")
		Map<String, Course> coursesByName = new HashMap<>();

		Student() {
		}

		Student(long id, String name) {
			this.id = id;
			this.name = name;
		}
	}

	@Audited
	@Entity(name = "Course")
	static class Course {
		@Id
		long id;
		String name;

		Course() {
		}

		Course(long id, String name) {
			this.id = id;
			this.name = name;
		}
	}
}
