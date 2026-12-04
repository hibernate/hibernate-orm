package org.hibernate.orm.test.envers.integration.reventity;

import org.hibernate.dialect.CockroachDialect;
import org.hibernate.envers.AuditReader;
import org.hibernate.envers.AuditReaderFactory;
import org.hibernate.envers.exception.RevisionDoesNotExistException;
import org.hibernate.orm.test.envers.entities.StrTestEntity;
import org.hibernate.testing.envers.junit.EnversTest;
import org.hibernate.testing.orm.junit.BeforeClassTemplate;
import org.hibernate.testing.orm.junit.EntityManagerFactoryScope;
import org.hibernate.testing.orm.junit.Jpa;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * @author Adam Warski (adam at warski dot org)
 */
@EnversTest
@Jpa(annotatedClasses = {StrTestEntity.class, InheritedRevEntity.class})
public class Inherited {
	private Integer id;
	private int firstRevision;
	private int secondRevision;
	private long timestamp1;
	private long timestamp2;
	private long timestamp3;

	@BeforeClassTemplate
	public void initData(EntityManagerFactoryScope scope) throws InterruptedException {
		timestamp1 = System.currentTimeMillis();

		Thread.sleep( 100 );

		// First committed revision
		scope.inTransaction( em -> {
			StrTestEntity te = new StrTestEntity( "x" );
			em.persist( te );
			id = te.getId();
		} );

		timestamp2 = System.currentTimeMillis();

		Thread.sleep( 100 );

		// Consume a revision number without retaining a revision entity, so the
		// assertions exercise a gap instead of depending on consecutive IDs.
		scope.inEntityManager( em -> {
			em.getTransaction().begin();
			try {
				AuditReaderFactory.get( em ).getCurrentRevision( InheritedRevEntity.class, true );
			}
			finally {
				em.getTransaction().rollback();
			}
		} );

		// Second committed revision
		scope.inTransaction( em -> {
			StrTestEntity te = em.find( StrTestEntity.class, id );
			te.setStr( "y" );
		} );

		timestamp3 = System.currentTimeMillis();

		// Obtain the generated IDs independently of the audit-reader APIs tested below.
		scope.inEntityManager( em -> {
			final var revisions = em.createQuery(
					"select r.id from InheritedRevEntity r order by r.id", Integer.class ).getResultList();
			assertEquals( 2, revisions.size() );
			firstRevision = revisions.get( 0 );
			secondRevision = revisions.get( 1 );
			assertTrue( firstRevision < secondRevision );
		} );
	}

	@Test
	public void testTimestamps1(EntityManagerFactoryScope scope) {
		scope.inEntityManager( em -> {
			final var auditReader = AuditReaderFactory.get( em );
			assertThrows( RevisionDoesNotExistException.class,
					() -> auditReader.getRevisionNumberForDate( new Date( timestamp1 ) ) );
		} );
	}

	@Test
	@SkipForDialect(dialectClass = CockroachDialect.class, reason = "Fails because of int size")
	public void testTimestamps(EntityManagerFactoryScope scope) {
		scope.inEntityManager( em -> {
			final var auditReader = AuditReaderFactory.get( em );
			assertEquals( firstRevision, auditReader.getRevisionNumberForDate( new Date( timestamp2 ) ).intValue() );
			assertEquals( secondRevision, auditReader.getRevisionNumberForDate( new Date( timestamp3 ) ).intValue() );
		} );
	}

	@Test
	public void testDatesForRevisions(EntityManagerFactoryScope scope) {
		scope.inEntityManager( em -> {
			AuditReader vr = AuditReaderFactory.get( em );
			assertEquals( firstRevision, vr.getRevisionNumberForDate( vr.getRevisionDate( firstRevision ) ).intValue() );
			assertEquals( secondRevision, vr.getRevisionNumberForDate( vr.getRevisionDate( secondRevision ) ).intValue() );
		} );
	}

	@Test
	public void testRevisionsForDates(EntityManagerFactoryScope scope) {
		scope.inEntityManager( em -> {
			AuditReader vr = AuditReaderFactory.get( em );

			assertTrue( vr.getRevisionDate( vr.getRevisionNumberForDate( new Date( timestamp2 ) ) )
								.getTime() <= timestamp2 );
			assertTrue( vr.getRevisionDate( secondRevision )
								.getTime() > timestamp2 );

			assertTrue( vr.getRevisionDate( vr.getRevisionNumberForDate( new Date( timestamp3 ) ) )
								.getTime() <= timestamp3 );
		} );
	}

	@Test
	public void testFindRevision(EntityManagerFactoryScope scope) {
		scope.inEntityManager( em -> {
			AuditReader vr = AuditReaderFactory.get( em );

			long rev1Timestamp = vr.findRevision( InheritedRevEntity.class, firstRevision ).getTimestamp();
			assertTrue( rev1Timestamp > timestamp1 );
			assertTrue( rev1Timestamp <= timestamp2 );

			long rev2Timestamp = vr.findRevision( InheritedRevEntity.class, secondRevision ).getTimestamp();
			assertTrue( rev2Timestamp > timestamp2 );
			assertTrue( rev2Timestamp <= timestamp3 );
		} );
	}

	@Test
	public void testFindRevisions(EntityManagerFactoryScope scope) {
		scope.inEntityManager( em -> {
			AuditReader vr = AuditReaderFactory.get( em );

			Set<Number> revNumbers = new HashSet<Number>();
			revNumbers.add( firstRevision );
			revNumbers.add( secondRevision );

			Map revisionMap = vr.findRevisions( InheritedRevEntity.class, revNumbers );
			assertEquals( 2, revisionMap.size() );
			assertEquals( vr.findRevision( InheritedRevEntity.class, firstRevision ), revisionMap.get( firstRevision ) );
			assertEquals( vr.findRevision( InheritedRevEntity.class, secondRevision ), revisionMap.get( secondRevision ) );
		} );
	}

	@Test
	public void testRevisionsCounts(EntityManagerFactoryScope scope) {
		scope.inEntityManager( em -> {
			assertEquals( Arrays.asList( firstRevision, secondRevision ), AuditReaderFactory.get( em ).getRevisions( StrTestEntity.class, id ) );
		} );
	}

	@Test
	public void testHistoryOfId1(EntityManagerFactoryScope scope) {
		scope.inEntityManager( em -> {
			StrTestEntity ver1 = new StrTestEntity( "x", id );
			StrTestEntity ver2 = new StrTestEntity( "y", id );

			final var auditReader = AuditReaderFactory.get( em );
			assertEquals( ver1, auditReader.find( StrTestEntity.class, id, firstRevision ) );
			assertEquals( ver2, auditReader.find( StrTestEntity.class, id, secondRevision ) );
		} );
	}
}
