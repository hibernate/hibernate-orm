package org.hibernate.orm.test.type.descriptor;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.ColumnTransformer;
import org.hibernate.annotations.JdbcType;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.jdbc.Size;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.type.descriptor.ParameterContext;
import org.hibernate.type.descriptor.ValueBinder;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.jdbc.BasicBinder;
import org.hibernate.type.descriptor.jdbc.IntegerJdbcType;
import org.hibernate.type.descriptor.jdbc.VarcharJdbcType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Verifies which {@link ParameterContext} is passed to a {@link ValueBinder}.
 */
@JiraKey("HHH-21359")
@SessionFactory
@DomainModel(annotatedClasses = { ParameterContextTest.ContextEntity.class, ParameterContextTest.Numbers.class })
public class ParameterContextTest {

	static final List<String> BINDINGS = new ArrayList<>();

	@BeforeEach
	void cleanup(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
		BINDINGS.clear();
	}

	@AfterAll
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void insert(SessionFactoryScope scope) {
		scope.inTransaction( s -> s.persist( new ContextEntity( 1, "plain", "transformed" ) ) );
		assertEquals(
				List.of( "plain=DIRECT_COLUMN_VALUE", "transformed=OTHER" ),
				BINDINGS.stream().sorted().toList()
		);
	}

	@Test
	void update(SessionFactoryScope scope) {
		scope.inTransaction( s -> s.persist( new ContextEntity( 1, "a", "b" ) ) );
		BINDINGS.clear();
		scope.inTransaction( s -> {
			final ContextEntity entity = s.find( ContextEntity.class, 1 );
			entity.plain = "plain";
			entity.transformed = "transformed";
		} );
		assertEquals(
				List.of( "plain=DIRECT_COLUMN_VALUE", "transformed=OTHER" ),
				BINDINGS.stream().sorted().toList()
		);
	}

	@Test
	void statelessInsertAndUpdate(SessionFactoryScope scope) {
		scope.inStatelessTransaction( s -> s.insert( new ContextEntity( 1, "a", "b" ) ) );
		assertEquals( List.of( "a=DIRECT_COLUMN_VALUE", "b=OTHER" ), BINDINGS.stream().sorted().toList() );
		BINDINGS.clear();
		scope.inStatelessTransaction( s -> s.update( new ContextEntity( 1, "c", "d" ) ) );
		assertEquals( List.of( "c=DIRECT_COLUMN_VALUE", "d=OTHER" ), BINDINGS.stream().sorted().toList() );
	}

	/**
	 * In a restriction, a parameter is never a direct column value
	 */
	@Test
	void restriction(SessionFactoryScope scope) {
		scope.inTransaction( s -> s.createSelectionQuery( "from ContextEntity where plain = :p", ContextEntity.class )
				.setParameter( "p", "plain" )
				.getResultList() );
		assertEquals( List.of( "plain=OTHER" ), BINDINGS );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21501")
	void hqlUpdateTransformedParameter(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new ContextEntity( 1, "a", "b" ) ) );
		BINDINGS.clear();
		try {
			scope.inTransaction( session -> {
				session.createMutationQuery( "update ContextEntity set transformed = :p where id = 1" )
						.setParameter( "p", "UPPER" )
						.executeUpdate();
				assertEquals( List.of( "UPPER=OTHER" ), BINDINGS );
				assertEquals( "upper", session.find( ContextEntity.class, 1 ).transformed );
			} );
		}
		finally {
			scope.dropData();
		}
	}

	@Test
	void hqlUpdate(SessionFactoryScope scope) {
		scope.inTransaction( s -> s.persist( new ContextEntity( 1, "a", "b" ) ) );
		BINDINGS.clear();
		scope.inTransaction( s -> s.createMutationQuery( "update ContextEntity set plain = :p where id = 1" )
				.setParameter( "p", "plain" )
				.executeUpdate() );
		assertEquals( List.of( "plain=DIRECT_COLUMN_VALUE" ), BINDINGS );
	}

	/**
	 * Every occurrence of a parameter has its own context
	 */
	@Test
	void hqlUpdateSameParameterInRestriction(SessionFactoryScope scope) {
		scope.inTransaction( s -> s.createMutationQuery( "update ContextEntity set plain = :p where plain <> :p" )
				.setParameter( "p", "plain" )
				.executeUpdate() );
		assertEquals( List.of( "plain=DIRECT_COLUMN_VALUE", "plain=OTHER" ), BINDINGS );
	}

	/**
	 * A parameter which is part of an expression is not a direct column value
	 */
	@Test
	void hqlUpdateExpression(SessionFactoryScope scope) {
		scope.inTransaction( s -> s.createMutationQuery( "update ContextEntity set plain = coalesce(:p, plain)" )
				.setParameter( "p", "plain" )
				.executeUpdate() );
		assertEquals( List.of( "plain=OTHER" ), BINDINGS );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void hqlInsertValues(SessionFactoryScope scope) {
		scope.inTransaction( s -> s.createMutationQuery( "insert into ContextEntity (id, plain) values (1, :p)" )
				.setParameter( "p", "plain" )
				.executeUpdate() );
		assertInsertBinding( scope, 1 );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void hqlInsertMultipleValues(SessionFactoryScope scope) {
		scope.inTransaction( s -> s.createMutationQuery(
						"insert into ContextEntity (id, plain) values (1, :p), (2, 'other')"
				)
				.setParameter( "p", "plain" )
				.executeUpdate() );
		assertInsertBinding( scope, 2 );
	}

	private static void assertInsertBinding(SessionFactoryScope scope, int rowCount) {
		// Only native VALUES binds the parameter directly to the target column.
		final var dialect = scope.getSessionFactory().getJdbcServices().getDialect();
		final boolean nativeValues = dialect.getValuesListSupport().supportsInsert( rowCount );
		assertEquals( List.of( nativeValues ? "plain=DIRECT_COLUMN_VALUE" : "plain=OTHER" ), BINDINGS );
	}

	@Test
	void hqlInsertSelect(SessionFactoryScope scope) {
		scope.inTransaction( s -> s.persist( new ContextEntity( 1, "a", "b" ) ) );
		BINDINGS.clear();
		scope.inTransaction( s -> s.createMutationQuery(
						"insert into ContextEntity (id, plain) select e.id + 1, :p from ContextEntity e" )
				.setParameter( "p", "plain" )
				.executeUpdate() );
		assertEquals( List.of( "plain=OTHER" ), BINDINGS );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	void jdbcWrappingAndColumnTransformation(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Numbers() ) );
		scope.inTransaction( session -> {
			final var numbers = session.find( Numbers.class, 1 );
			assertEquals( 13, numbers.plain );
			assertEquals( 3, numbers.readOnly );
			// The JDBC type adds ten before the write template doubles the result.
			assertEquals( 26, numbers.doubled );
			numbers.doubled = 4;
		} );
		scope.inTransaction( session -> {
			assertEquals( 28, session.find( Numbers.class, 1 ).doubled );
			session.createMutationQuery( "update Numbers set doubled = :p" )
					.setParameter( "p", 5 )
					.executeUpdate();
		} );
		scope.inTransaction( session -> {
			assertEquals( 30, session.find( Numbers.class, 1 ).doubled );
			session.createMutationQuery( "update Numbers set doubled = coalesce(:p, plain)" )
					.setParameter( "p", 7 )
					.executeUpdate();
		} );
		scope.inTransaction( session -> {
			assertEquals( 34, session.find( Numbers.class, 1 ).doubled );
			session.createMutationQuery( "update Numbers set doubled = plain + 1" ).executeUpdate();
		} );
		scope.inSession( session -> assertEquals( 28, session.find( Numbers.class, 1 ).doubled ) );
	}

	@Entity(name = "Numbers")
	@Table(name = "wrapped_numbers")
	static class Numbers {
		@Id
		int id = 1;

		@JdbcType(OffsetJdbcType.class)
		@Column(updatable = false)
		int plain = 3;

		@JdbcType(OffsetJdbcType.class)
		@Column(name = "read_number")
		@ColumnTransformer(read = "read_number - 10")
		int readOnly = 3;

		@JdbcType(OffsetJdbcType.class)
		@ColumnTransformer(write = "? * 2")
		int doubled = 3;
	}

	public static class OffsetJdbcType extends IntegerJdbcType {
		@Override
		public void appendWriteExpression(
				String expression,
				Size size,
				SqlAppender appender,
				Dialect dialect
		) {
			appender.append( '(' );
			appender.append( expression );
			appender.append( " + 10)" );
		}
	}

	@Entity(name = "ContextEntity")
	@Table(name = "ParameterContextEntity")
	static class ContextEntity {
		@Id
		int id;
		@JdbcType(RecordingJdbcType.class)
		String plain;
		@JdbcType(RecordingJdbcType.class)
		@Column(name = "transformed_")
		@ColumnTransformer(write = "lower(?)")
		String transformed;
		@JdbcType(RecordingJdbcType.class)
		String other;

		ContextEntity() {
		}

		ContextEntity(int id, String plain, String transformed) {
			this.id = id;
			this.plain = plain;
			this.transformed = transformed;
		}
	}

	public static class RecordingJdbcType extends VarcharJdbcType {
		@Override
		public <X> ValueBinder<X> getBinder(JavaType<X> javaType) {
			return new BasicBinder<>( javaType, this ) {
				@Override
				protected void doBind(
						PreparedStatement st,
						X value,
						int index,
						WrapperOptions options,
						ParameterContext context) throws SQLException {
					BINDINGS.add( value + "=" + context );
					doBind( st, value, index, options );
				}

				@Override
				protected void doBind(PreparedStatement st, X value, int index, WrapperOptions options)
						throws SQLException {
					st.setString( index, javaType.unwrap( value, String.class, options ) );
				}

				@Override
				protected void doBind(CallableStatement st, X value, String name, WrapperOptions options)
						throws SQLException {
					st.setString( name, javaType.unwrap( value, String.class, options ) );
				}
			};
		}
	}
}
