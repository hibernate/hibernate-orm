package org.hibernate.orm.test.mapping.generics;

import java.io.Serializable;
import java.util.List;

import jakarta.persistence.Basic;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.MappedSuperclass;

import org.hibernate.Batch;
import org.hibernate.query.QueryArgumentException;
import org.hibernate.mapping.BasicValue;
import org.hibernate.cfg.MappingSettings;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Covers hierarchy-local storage for reused mapped-superclass declarations,
/// intermediate generic applications and concrete roots.
///
/// @author Steve Ebersole
@Jira("https://hibernate.atlassian.net/browse/HHH-20641")
@DomainModel(annotatedClasses = {
		SharedGenericInheritanceTest.Common.class,
		SharedGenericInheritanceTest.SingleRoot.class,
		SharedGenericInheritanceTest.SingleText.class,
		SharedGenericInheritanceTest.SingleNumber.class,
		SharedGenericInheritanceTest.JoinedRoot.class,
		SharedGenericInheritanceTest.JoinedText.class,
		SharedGenericInheritanceTest.JoinedMiddle.class,
		SharedGenericInheritanceTest.JoinedNumber.class,
		SharedGenericInheritanceTest.ConcreteRoot.class,
		SharedGenericInheritanceTest.ConcreteText.class,
		SharedGenericInheritanceTest.ConcreteNumber.class,
		SharedGenericInheritanceTest.FixedText.class,
		SharedGenericInheritanceTest.Anchor.class,
		SharedGenericInheritanceTest.Between.class,
		SharedGenericInheritanceTest.BranchText.class,
		SharedGenericInheritanceTest.BranchNumber.class
})
// The inherited Serializable declaration intentionally selects serialized storage.
@ServiceRegistry(settings = @Setting(name = MappingSettings.JAVA_SERIALIZATION, value = "allow"))
@SessionFactory(useCollectingStatementObserver = true)
class SharedGenericInheritanceTest {
	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void batchRootAssignmentsValidateEveryConcreteApplication(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var observer = scope.getCollectingStatementObserver();
			for ( var restriction : List.of( "", " where type(g) = SharedSingleText" ) ) {
				try ( var batch = session.createBatch(
						"update SharedSingleRoot g set g.payload = :value" + restriction,
						new Batch.Size( 2 )
				) ) {
					observer.clear();
					assertThatThrownBy( () -> batch.add( row -> row.setParameter( "value", "invalid for Number" ) ) )
							.isInstanceOf( QueryArgumentException.class );
					assertThat( observer.getSqlQueries() ).isEmpty();
				}
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void batchRootLiteralAssignmentsValidateEveryConcreteApplication(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			assertThatThrownBy( () -> {
				try ( var batch = session.createBatch(
						"update SharedSingleRoot g set g.payload = 'invalid for Number'",
						new Batch.Size( 2 )
				) ) {
					batch.add( row -> {} ).execute();
				}
			} ).isInstanceOf( RuntimeException.class ).hasMessageContaining( "generic" );
			assertThat( observer.getSqlQueries() ).isEmpty();
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21393")
	void batchRootNullAssignmentsRemainCompatible(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( row( new SingleText(), 1L, "text" ) );
			session.persist( row( new SingleNumber(), 2L, 42 ) );
		} );
		scope.inTransaction( session -> {
			try ( var batch = session.createBatch(
					"update SharedSingleRoot g set g.payload = :value",
					new Batch.Size( 2 )
			) ) {
				batch.add( row -> row.setParameter( "value", null ) ).execute();
			}
			assertThat( session.find( SingleText.class, 1L ).payload ).isNull();
			assertThat( session.find( SingleNumber.class, 2L ).payload ).isNull();
		} );
	}

	@Test
	void sharedStorageAcrossInheritanceStrategies(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( var row : List.of(
					row( new SingleText(), 1L, "42" ),
					row( new SingleNumber(), 2L, 42 ),
					row( new JoinedText(), 3L, "42" ),
					row( new JoinedNumber(), 4L, 42 ),
					row( new ConcreteRoot<>(), 5L, "base" ),
					row( new ConcreteText(), 6L, "42" ),
					row( new ConcreteNumber(), 7L, 42 ),
					row( new FixedText(), 8L, "separate hierarchy" )
			) ) {
				session.persist( row );
			}
		} );
		scope.inTransaction( session -> {
			for ( var name : List.of( "SharedSingleRoot", "SharedJoinedRoot" ) ) {
				assertThat( session.createSelectionQuery(
						"select e.payload from " + name + " e order by e.id",
						Serializable.class
				).getResultList() ).containsExactly( "42", 42 );
			}
			assertThat( session.createSelectionQuery(
					"select e.payload from SharedConcreteRoot e order by e.id",
					Serializable.class
			).getResultList() ).containsExactly( "base", "42", 42 );
			assertThat( session.find( JoinedNumber.class, 4L ).payload ).isEqualTo( 42 );
			assertThat( session.find( FixedText.class, 8L ).payload ).isEqualTo( "separate hierarchy" );
		} );
	}

	@Test
	void mappedSuperclassGroupsAreHierarchyLocal(DomainModelScope scope) {
		final var metadata = scope.getDomainModel();
		final var single = (BasicValue) metadata.getEntityBinding( SingleRoot.class.getName() )
				.getProperty( "payload" ).getValue();
		final var joined = (BasicValue) metadata.getEntityBinding( JoinedRoot.class.getName() )
				.getProperty( "payload" ).getValue();
		final var fixed = (BasicValue) metadata.getEntityBinding( FixedText.class.getName() )
				.getProperty( "payload" ).getValue();
		assertThat( single ).isNotSameAs( joined ).isNotSameAs( fixed );
		assertThat( single.requireResolution().getJdbcType().isBinary() ).isTrue();
		assertThat( joined.requireResolution().getJdbcType().isBinary() ).isTrue();
		assertThat( fixed.requireResolution().getJdbcType().isString() ).isTrue();
		for ( var type : List.of( JoinedMiddle.class, JoinedNumber.class ) ) {
			final var application = (BasicValue) metadata.getEntityBinding( type.getName() )
					.getProperty( "payload" ).getValue();
			assertThat( application.getRelationalDeclaration() ).isSameAs( joined );
			assertThat( application.requireResolution().getDomainJavaType().getJavaTypeClass() )
					.isEqualTo( Integer.class );
		}
	}

	@Test
	void mappedSuperclassBetweenEntityLevelsSharesOnlyItsDeclaration(SessionFactoryScope scope, DomainModelScope model) {
		final var metadata = model.getDomainModel();
		assertThat( metadata.getEntityBinding( Anchor.class.getName() ).getProperties() ).isEmpty();
		final var textValue = (BasicValue) metadata.getEntityBinding( BranchText.class.getName() )
				.getProperty( "payload" ).getValue();
		final var numberValue = (BasicValue) metadata.getEntityBinding( BranchNumber.class.getName() )
				.getProperty( "payload" ).getValue();
		assertThat( textValue.getRelationalDeclaration() ).isNotNull().isSameAs( numberValue.getRelationalDeclaration() );
		assertThat( textValue.requireResolution().getJdbcType().isBinary() ).isTrue();
		assertThat( numberValue.requireResolution().getJdbcType() ).isSameAs( textValue.requireResolution().getJdbcType() );
		scope.inTransaction( session -> {
			final var text = new BranchText();
			text.id = 21L;
			text.payload = "42";
			session.persist( text );
			final var number = new BranchNumber();
			number.id = 22L;
			number.payload = 42;
			session.persist( number );
		} );
		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery( "from SharedAnchor a order by a.id", Anchor.class ).getResultList() )
					.hasSize( 2 );
			assertThat( session.find( BranchText.class, 21L ).payload ).isEqualTo( "42" );
			assertThat( session.find( BranchNumber.class, 22L ).payload ).isEqualTo( 42 );
		} );
	}

	@Entity(name = "SharedAnchor")
	@Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
	abstract static class Anchor {
		@Id
		Long id;
	}

	@MappedSuperclass
	abstract static class Between<T extends Serializable> extends Anchor {
		@Basic
		T payload;
	}

	@Entity(name = "SharedBranchText")
	static class BranchText extends Between<String> {
	}

	@Entity(name = "SharedBranchNumber")
	static class BranchNumber extends Between<Integer> {
	}

	private static <T extends Serializable> Common<T> row(Common<T> row, Long id, T payload) {
		row.id = id;
		row.payload = payload;
		return row;
	}

	@MappedSuperclass
	static class Common<T extends Serializable> {
		@Id
		Long id;
		@Basic
		T payload;
	}

	@Entity(name = "SharedSingleRoot")
	@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
	abstract static class SingleRoot<T extends Serializable> extends Common<T> {
	}

	@Entity(name = "SharedSingleText")
	static class SingleText extends SingleRoot<String> {
	}

	@Entity(name = "SharedSingleNumber")
	static class SingleNumber extends SingleRoot<Integer> {
	}

	@Entity(name = "SharedJoinedRoot")
	@Inheritance(strategy = InheritanceType.JOINED)
	abstract static class JoinedRoot<T extends Serializable> extends Common<T> {
	}

	@Entity(name = "SharedJoinedText")
	static class JoinedText extends JoinedRoot<String> {
	}

	@Entity(name = "SharedJoinedMiddle")
	abstract static class JoinedMiddle extends JoinedRoot<Integer> {
	}

	@Entity(name = "SharedJoinedNumber")
	static class JoinedNumber extends JoinedMiddle {
	}

	@Entity(name = "SharedConcreteRoot")
	@Inheritance(strategy = InheritanceType.TABLE_PER_CLASS)
	static class ConcreteRoot<T extends Serializable> extends Common<T> {
	}

	@Entity(name = "SharedConcreteText")
	static class ConcreteText extends ConcreteRoot<String> {
	}

	@Entity(name = "SharedConcreteNumber")
	static class ConcreteNumber extends ConcreteRoot<Integer> {
	}

	@Entity(name = "SeparateFixedText")
	static class FixedText extends Common<String> {
	}
}
