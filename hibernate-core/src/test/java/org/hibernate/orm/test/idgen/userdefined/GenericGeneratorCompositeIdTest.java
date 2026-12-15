package org.hibernate.orm.test.idgen.userdefined;

import java.util.EnumSet;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

import org.hibernate.annotations.GenericGenerator;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.generator.BeforeExecutionGenerator;
import org.hibernate.generator.GeneratorCreationContext;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.id.Configurable;
import org.hibernate.generator.EventType;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Embeddable;
import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Test a generator declared with {@link GenericGenerator} on an attribute of a composite id.
 * <p>
 * {@link org.hibernate.id.GenericGeneratorGeneration} implements both {@link BeforeExecutionGenerator}
 * and {@link org.hibernate.generator.OnExecutionGenerator}, but the generator in this test only
 * generates the value before execution.
 */
@DomainModel(annotatedClasses = {
		GenericGeneratorCompositeIdTest.IdClassEntity.class,
		GenericGeneratorCompositeIdTest.EmbeddedIdEntity.class,
		GenericGeneratorCompositeIdTest.MultiCounterEntity.class
})
@SessionFactory
public class GenericGeneratorCompositeIdTest {

	@BeforeAll
	static void configuredChildrenHaveNoSqlInitializationBeforeFactory(SessionFactoryScope scope) {
		scope.getMetadataImplementor();
		assertThat( CounterGenerator.constructions ).hasValue( 4 );
		assertThat( CounterGenerator.byRole ).hasSize( 4 );
		CounterGenerator.byRole.values().forEach( generator -> {
			assertThat( generator.configurations ).isEqualTo( 1 );
			assertThat( generator.initializations ).isEqualTo( 0 );
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@JiraKey( "HHH-21001" )
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void testIdClass(SessionFactoryScope scope) {
		final IdClassEntity entity = new IdClassEntity( 1L, "IdClass" );
		scope.inTransaction( session -> session.persist( entity ) );
		assertThat( entity.id ).isNotNull();
		assertChildLifecycle( scope, IdClassEntity.class, "id" );

		scope.inTransaction( session -> {
			final IdClassEntity found = session.find( IdClassEntity.class, new IdClassPk( entity.version, entity.id ) );
			assertThat( found ).isNotNull();
			assertThat( found.name ).isEqualTo( entity.name );
		} );
	}

	@Test
	@JiraKey( "HHH-21001" )
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void testEmbeddedId(SessionFactoryScope scope) {
		final EmbeddedIdEntity entity = new EmbeddedIdEntity( new EmbeddedPk( 1L ), "EmbeddedId" );
		scope.inTransaction( session -> session.persist( entity ) );
		assertThat( entity.pk.id ).isNotNull();
		assertChildLifecycle( scope, EmbeddedIdEntity.class, "id" );

		scope.inTransaction( session -> {
			final EmbeddedIdEntity found = session.find( EmbeddedIdEntity.class, entity.pk );
			assertThat( found ).isNotNull();
			assertThat( found.name ).isEqualTo( entity.name );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void twoGeneratedChildrenEachInitializeOnce(SessionFactoryScope scope) {
		final var entity = new MultiCounterEntity();
		scope.inTransaction( session -> session.persist( entity ) );
		assertThat( entity.firstNumber ).isNotNull();
		assertThat( entity.secondNumber ).isNotNull();
		assertChildLifecycle( scope, MultiCounterEntity.class, "firstNumber" );
		assertChildLifecycle( scope, MultiCounterEntity.class, "secondNumber" );
		scope.inTransaction( session -> assertThat( session.find(
				MultiCounterEntity.class,
				new MultiCounterPk( entity.firstNumber, entity.secondNumber )
		) ).isNotNull() );
	}

	private static void assertChildLifecycle(SessionFactoryScope scope, Class<?> entityClass, String attribute) {
		final var rootName = scope.getMetadataImplementor().getEntityBinding( entityClass.getName() ).getEntityName();
		final var generator = CounterGenerator.byRole.get( rootName + "#" + attribute );
		assertThat( generator ).isNotNull();
		assertThat( CounterGenerator.constructions ).hasValue( 4 );
		assertThat( generator.configurations ).isEqualTo( 1 );
		assertThat( generator.initializations ).isEqualTo( 1 );
		assertThat( generator.generating ).isSameAs( generator );
	}

	@Entity(name = "MultiCounterEntity")
	@IdClass(MultiCounterPk.class)
	public static class MultiCounterEntity {
		@Id
		@GeneratedValue
		@GenericGenerator(type = CounterGenerator.class)
		@Column(name = "first_number")
		Long firstNumber;
		@Id
		@GeneratedValue
		@GenericGenerator(type = CounterGenerator.class)
		@Column(name = "second_number")
		Long secondNumber;
	}

	public record MultiCounterPk(Long firstNumber, Long secondNumber) {
	}

	public static class CounterGenerator implements BeforeExecutionGenerator, Configurable {
		private static final AtomicInteger constructions = new AtomicInteger();
		private static final ConcurrentHashMap<String, CounterGenerator> byRole = new ConcurrentHashMap<>();
		private int configurations;
		private int initializations;
		private CounterGenerator generating;

		public CounterGenerator() {
			constructions.incrementAndGet();
		}

		@Override
		public void configure(GeneratorCreationContext context, Properties parameters) {
			configurations++;
			byRole.put( context.getRootClass().getEntityName() + "#" + context.getProperty().getName(), this );
		}

		@Override
		public void initialize(SqlStringGenerationContext context) {
			initializations++;
		}

		private final AtomicLong counter = new AtomicLong();

		@Override
		public Object generate(SharedSessionContractImplementor session, Object owner, Object currentValue, EventType eventType) {
			assertThat( initializations ).isEqualTo( 1 );
			generating = this;
			return counter.incrementAndGet();
		}

		@Override
		public EnumSet<EventType> getEventTypes() {
			return EnumSet.of( EventType.INSERT );
		}
	}

	@Entity(name = "IdClassEntity")
	@IdClass(IdClassPk.class)
	public static class IdClassEntity {
		@Id
		Long version;

		@Id
		@GeneratedValue
		@GenericGenerator(type = CounterGenerator.class)
		Long id;

		String name;

		public IdClassEntity() {
		}

		public IdClassEntity(Long version, String name) {
			this.version = version;
			this.name = name;
		}
	}

	public record IdClassPk(Long version, Long id) {
	}

	@Entity(name = "EmbeddedIdEntity")
	public static class EmbeddedIdEntity {
		@EmbeddedId
		EmbeddedPk pk;

		String name;

		public EmbeddedIdEntity() {
		}

		public EmbeddedIdEntity(EmbeddedPk pk, String name) {
			this.pk = pk;
			this.name = name;
		}
	}

	@Embeddable
	public static class EmbeddedPk {
		Long version;

		@GeneratedValue
		@GenericGenerator(type = CounterGenerator.class)
		Long id;

		public EmbeddedPk() {
		}

		public EmbeddedPk(Long version) {
			this.version = version;
		}

		@Override
		public boolean equals(Object o) {
			return o instanceof EmbeddedPk that
				&& Objects.equals( version, that.version )
				&& Objects.equals( id, that.id );
		}

		@Override
		public int hashCode() {
			return Objects.hash( version, id );
		}
	}
}
