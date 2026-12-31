package org.hibernate.orm.test.mapping.basic;

import java.util.Date;

import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Temporal;
import jakarta.persistence.TemporalType;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.engine.spi.Managed;
import org.hibernate.testing.bytecode.enhancement.extension.BytecodeEnhanced;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.util.ReflectionUtil;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

@DomainModel(annotatedClasses = { FinalEmbeddableFieldTest.EntityWithFinalField.class, FinalEmbeddableFieldTest.MutableNestedEntity.class })
@SessionFactory(useCollectingStatementObserver = true)
@BytecodeEnhanced(runNotEnhancedAsWell = true)
public class FinalEmbeddableFieldTest {

	@BeforeAll
	static void assumeEnhancedOrNoIllegalFinalFieldMutation() {
		boolean enhanced = Managed.class.isAssignableFrom( EntityWithFinalField.class );

		assumeFalse( ReflectionUtil.isFinalFieldMutationDenied() && !enhanced,
				"Skipping non-enhanced variant when JVM denies final field mutation" );
	}

	@Test
	public void finalFieldNotUpdatable(SessionFactoryScope scope) {
		var statementInspector = scope.getCollectingStatementObserver();

		var persistedEntity = new EntityWithFinalField( new EmbeddableWithFinalField( "foo", "foo".toCharArray() ) );
		persistedEntity.setName( "Some name" );
		scope.inTransaction( s -> {
			s.persist( persistedEntity );
		} );

		statementInspector.clear();

		scope.inTransaction( s -> {
			var entity = s.find( EntityWithFinalField.class, persistedEntity.getId() );
			entity.setName( "Updated name" );
		} );

		assertEquals( 2, statementInspector.getSqlQueries().size() );
		String select = statementInspector.getSqlQueries().get( 0 );
		String update = statementInspector.getSqlQueries().get( 1 );
		assertTrue( select.startsWith( "select" ) );
		assertTrue( update.startsWith( "update" ) );
		assertFalse( update.contains( "immutable" ) );
		assertTrue( update.contains( "mutable" ) );
	}

	@Test
	public void finalImmutableFieldNotDirtyChecked(SessionFactoryScope scope) {
		var statementInspector = scope.getCollectingStatementObserver();

		var persistedEntity = new EntityWithFinalField( new EmbeddableWithFinalField( "foo", "foo".toCharArray() ) );
		persistedEntity.setName( "Some name" );
		scope.inTransaction( s -> {
			s.persist( persistedEntity );
		} );

		statementInspector.clear();

		scope.inTransaction( s -> {
			var entity = s.find( EntityWithFinalField.class, persistedEntity.getId() );
			// Modify the final field via reflection
			try {
				var field = EmbeddableWithFinalField.class.getDeclaredField( "immutable" );
				field.setAccessible( true );
				field.set( entity.embeddable, "bar" );
			}
			catch (Exception e) {
				throw new RuntimeException( e );
			}
		} );

		assertEquals( 1, statementInspector.getSqlQueries().size() );
		assertTrue( statementInspector.getSqlQueries().get( 0 ).startsWith( "select" ) );
	}

	@Test
	public void finalMutableFieldDirtyChecked(SessionFactoryScope scope) {
		var statementInspector = scope.getCollectingStatementObserver();

		var persistedEntity = new EntityWithFinalField( new EmbeddableWithFinalField( "foo", "foo".toCharArray() ) );
		persistedEntity.setName( "Some name" );
		scope.inTransaction( s -> {
			s.persist( persistedEntity );
		} );

		statementInspector.clear();

		scope.inTransaction( s -> {
			var entity = s.find( EntityWithFinalField.class, persistedEntity.getId() );
			entity.embeddable.mutable[0] = 'b';
			entity.embeddable.mutable[1] = 'a';
			entity.embeddable.mutable[2] = 'r';
		} );

		assertEquals( 2, statementInspector.getSqlQueries().size() );
		assertTrue( statementInspector.getSqlQueries().get( 0 ).startsWith( "select" ) );
		assertTrue( statementInspector.getSqlQueries().get( 1 ).startsWith( "update" ) );
		scope.inTransaction( s -> assertArrayEquals(
				"bar".toCharArray(), s.find( EntityWithFinalField.class, persistedEntity.getId() ).embeddable.mutable
		) );
	}

	@Test
	public void nestedAndDirectMutableChanges(SessionFactoryScope scope) {
		scope.inTransaction( s -> s.persist( new MutableNestedEntity( 1L ) ) );
		var observer = scope.getCollectingStatementObserver();
		observer.clear();
		scope.inTransaction( s -> s.find( MutableNestedEntity.class, 1L ) );
		assertEquals( 1, observer.getSqlQueries().size() );
		assertTrue( observer.getSqlQueries().get( 0 ).startsWith( "select" ) );

		observer.clear();
		scope.inTransaction( s -> {
			var entity = s.find( MutableNestedEntity.class, 1L );
			entity.nested.value.mutable[0] = 'b';
			entity.nested.value.mutable[1] = 'a';
			entity.nested.value.mutable[2] = 'r';
			entity.bytes[0] = 9;
			entity.date.setTime( 2000L );
			entity.name = "changed";
		} );
		assertEquals( 2, observer.getSqlQueries().size() );
		assertTrue( observer.getSqlQueries().get( 1 ).startsWith( "update" ) );
		scope.inTransaction( s -> {
			var entity = s.find( MutableNestedEntity.class, 1L );
			assertArrayEquals( "bar".toCharArray(), entity.nested.value.mutable );
			assertArrayEquals( new byte[] { 9, 2 }, entity.bytes );
			assertEquals( 2000L, entity.date.getTime() );
			assertEquals( "changed", entity.name );
		} );
	}

	@Test
	public void readOnlyMutableChangesNotFlushed(SessionFactoryScope scope) {
		scope.inTransaction( s -> s.persist( new MutableNestedEntity( 2L ) ) );
		var observer = scope.getCollectingStatementObserver();
		observer.clear();
		scope.inTransaction( s -> {
			var entity = s.find( MutableNestedEntity.class, 2L );
			s.setReadOnly( entity, true );
			entity.nested.value.mutable[0] = 'b';
			entity.bytes[0] = 9;
			entity.date.setTime( 2000L );
		} );
		assertEquals( 1, observer.getSqlQueries().size() );
		scope.inTransaction( s -> {
			var entity = s.find( MutableNestedEntity.class, 2L );
			assertArrayEquals( "foo".toCharArray(), entity.nested.value.mutable );
			assertArrayEquals( new byte[] { 1, 2 }, entity.bytes );
			assertEquals( 1000L, entity.date.getTime() );
		} );
	}

	@Entity(name = "MutableNestedEntity")
	@DynamicUpdate
	public static class MutableNestedEntity {
		@Id
		private Long id;
		private String name = "initial";
		private byte[] bytes = { 1, 2 };
		@Temporal(TemporalType.TIMESTAMP)
		private Date date = new Date( 1000L );
		@Embedded
		private NestedValue nested = new NestedValue();

		protected MutableNestedEntity() {
		}

		MutableNestedEntity(Long id) {
			this.id = id;
		}
	}

	@Embeddable
	public static class NestedValue {
		@Embedded
		private EmbeddableWithFinalField value = new EmbeddableWithFinalField( "foo", "foo".toCharArray() );
	}

	@Entity(name = "EntityWithFinalField")
	public static class EntityWithFinalField {

		@Id
		@GeneratedValue
		private Long id;

		private String name;

		@Embedded
		private final EmbeddableWithFinalField embeddable;

		protected EntityWithFinalField() {
			this.embeddable = null;
		}

		public EntityWithFinalField(EmbeddableWithFinalField embeddable) {
			this.embeddable = embeddable;
		}

		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}

		public EmbeddableWithFinalField getEmbeddable() {
			return embeddable;
		}
	}

	@Embeddable
	public static class EmbeddableWithFinalField {
		private final String immutable;
		private final char[] mutable;

		protected EmbeddableWithFinalField() {
			this.immutable = null;
			this.mutable = null;
		}

		public EmbeddableWithFinalField(String immutable, char[] mutable) {
			this.immutable = immutable;
			this.mutable = mutable;
		}
	}
}
