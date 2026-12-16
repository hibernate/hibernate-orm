package org.hibernate.orm.test.mapping.readwrite;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;

import org.hibernate.binder.AttributeBinder;
import org.hibernate.annotations.AttributeBinderType;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.dialect.SpannerPostgreSQLDialect;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.metamodel.mapping.ColumnValueTransformer;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.JdbcMappingContainer;
import org.hibernate.metamodel.mapping.internal.SqlTypedMappingImpl;
import org.hibernate.sql.ast.spi.translation.SqlAstNodeRenderingMode;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingExpression;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.exec.spi.SessionJdbcParameter;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.RetentionPolicy.RUNTIME;
import static org.assertj.core.api.Assertions.assertThat;

/// Exercises a [ColumnValueTransformer] whose expressions contain JDBC parameters.
@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
@DomainModel(annotatedClasses = ColumnValueTransformerTest.Counter.class)
@SessionFactory
public class ColumnValueTransformerTest {
	private static final int OFFSET = 1000;

	@AfterEach
	void clean(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncateMappedObjects();
	}

	@Test
	void persistFindAndUpdate(SessionFactoryScope scope) {
		final long id = scope.fromTransaction( session -> {
			final var counter = new Counter( "a", 1, 2 );
			session.persist( counter );
			return counter.id;
		} );
		assertStored( scope, id, 1, 2 );
		scope.inTransaction( session -> {
			final var counter = session.find( Counter.class, id );
			assertThat( counter.count ).isEqualTo( 1 );
			assertThat( counter.extra ).isEqualTo( 2 );
			counter.count = 3;
			counter.extra = 4;
		} );
		assertStored( scope, id, 3, 4 );
		scope.inTransaction( session -> assertThat(
				session.createSelectionQuery( "select name from Counter where count = :count", String.class )
						.setParameter( "count", 3 ).getSingleResult() ).isEqualTo( "a" ) );
	}

	@Test
	void optionalSecondaryRowLifecycle(SessionFactoryScope scope) {
		final long id = scope.fromTransaction( session -> {
			final var counter = new Counter( "a", 1, null );
			session.persist( counter );
			return counter.id;
		} );
		assertSecondaryRowAbsent( scope, id );
		for ( int extra : new int[] { 2, 4 } ) {
			scope.inTransaction( session -> session.find( Counter.class, id ).extra = extra );
			assertStored( scope, id, 1, extra );
		}
		scope.inTransaction( session -> session.find( Counter.class, id ).extra = null );
		assertSecondaryRowAbsent( scope, id );
		scope.inTransaction( session -> session.find( Counter.class, id ).extra = 6 );
		assertStored( scope, id, 1, 6 );
		scope.inTransaction( session -> assertThat( session.find( Counter.class, id ).extra ).isEqualTo( 6 ) );
	}

	private static void assertSecondaryRowAbsent(SessionFactoryScope scope, long id) {
		scope.inTransaction( session -> assertThat( session.createNativeQuery(
				"select count(*) from transformed_counter_extra where id = :id", Integer.class )
				.setParameter( "id", id ).getSingleResult() ).isZero() );
	}

	@Test
	void groupByAndDistinct(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Counter( "a", 1, 0 ) );
			session.persist( new Counter( "b", 1, 0 ) );
			session.persist( new Counter( "c", 2, 0 ) );
		} );
		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery(
					"select count, count(*) from Counter group by count order by count", Object[].class )
					.getResultList() )
					.containsExactly( new Object[] { 1, 2L }, new Object[] { 2, 1L } );
			assertThat( session.createSelectionQuery(
					"select distinct count from Counter order by count", Integer.class )
					.getResultList() )
					.containsExactly( 1, 2 );
		} );
	}

	@Test
	void mutationQueries(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThat( session.createMutationQuery(
					"insert into Counter (name, count, extra) values ('a', :count, 2)" )
					.setParameter( "count", 1 ).executeUpdate() ).isEqualTo( 1 );
			assertThat( session.createMutationQuery(
					"insert into Counter (name, count, extra) values ('b', :count, 3)" )
					.setParameter( "count", 2 ).executeUpdate() ).isEqualTo( 1 );
			assertThat( session.createMutationQuery(
					"update Counter set count = count + 10 where name = 'b'" )
					.executeUpdate() ).isEqualTo( 1 );
		} );
		assertCounters( scope, 1, 12 );
	}

	@Test
	@SkipForDialect(dialectClass = SpannerPostgreSQLDialect.class, reason = "Spanner doesn't support row_number")
	void insertSelect(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.persist( new Counter( "a", 1, 2 ) );
			session.flush();
			assertThat( session.createMutationQuery(
					"insert into Counter (name, count, extra) select 'b', count + 1, extra + 1 from Counter" )
					.executeUpdate() ).isEqualTo( 1 );
		} );
		assertCounters( scope, 1, 2 );
	}

	private static void assertCounters(SessionFactoryScope scope, int firstCount, int secondCount) {
		scope.inTransaction( session -> {
			final var counters = session.createSelectionQuery( "from Counter order by name", Counter.class )
					.getResultList();
			assertThat( counters ).extracting( counter -> counter.count ).containsExactly( firstCount, secondCount );
			assertThat( counters ).extracting( counter -> counter.extra ).containsExactly( 2, 3 );
			counters.forEach( counter -> assertStored( scope, counter.id, counter.count, counter.extra ) );
		} );
	}

	private static void assertStored(SessionFactoryScope scope, long id, int count, int extra) {
		scope.inTransaction( session -> {
			assertThat( session.createNativeQuery( "select stored_count from transformed_counter where id = :id", Integer.class )
					.setParameter( "id", id ).getSingleResult() ).isEqualTo( count + OFFSET );
			assertThat( session.createNativeQuery( "select extra from transformed_counter_extra where id = :id", Integer.class )
					.setParameter( "id", id ).getSingleResult() ).isEqualTo( extra + OFFSET );
		} );
	}

	@Entity(name = "Counter")
	@Table(name = "transformed_counter")
	@SecondaryTable(name = "transformed_counter_extra")
	public static class Counter {
		@Id
		@GeneratedValue
		Long id;
		String name;
		@Offset
		@Column(name = "stored_count")
		int count;
		@Offset
		@Column(table = "transformed_counter_extra")
		Integer extra;

		Counter() {
		}

		Counter(String name, int count, Integer extra) {
			this.name = name;
			this.count = count;
			this.extra = extra;
		}
	}

	@Retention(RUNTIME)
	@Target(FIELD)
	@AttributeBinderType(binder = OffsetBinder.class)
	public @interface Offset {
	}

	public static class OffsetBinder implements AttributeBinder<Offset> {
		@Override
		public void bind(Offset annotation, MetadataBuildingContext context, PersistentClass entity, Property property) {
			( (org.hibernate.mapping.Column) ( (BasicValue) property.getValue() ).getColumn() )
					.setValueTransformer( new OffsetTransformer() );
		}
	}

	/// Stores `value + 1000`, where the offset is a JDBC parameter.
	static class OffsetTransformer implements ColumnValueTransformer {
		@Override
		public Expression read(ColumnReference column) {
			return new OffsetExpression( column, '-' );
		}

		@Override
		public Expression write(Expression value) {
			return new OffsetExpression( value, '+' );
		}
	}

	record OffsetExpression(Expression value, char operator) implements SelfRenderingExpression {
		@Override
		public JdbcMappingContainer getExpressionType() {
			return value.getExpressionType();
		}

		@Override
		public void renderToSql(SqlAppender appender, SqlAstTranslator<?> walker, SessionFactoryImplementor factory) {
			appender.appendSql( '(' );
			walker.render( value, SqlAstNodeRenderingMode.NO_PLAIN_PARAMETER );
			appender.appendSql( operator );
			new OffsetParameter( factory.getTypeConfiguration().getBasicTypeForJavaType( Integer.class ) )
					.accept( walker );
			appender.appendSql( ')' );
		}
	}

	static class OffsetParameter extends SessionJdbcParameter {
		OffsetParameter(JdbcMapping jdbcMapping) {
			super( new SqlTypedMappingImpl( jdbcMapping ) );
		}

		@Override
		protected Object getSessionValue(SharedSessionContractImplementor session) {
			return OFFSET;
		}
	}
}
