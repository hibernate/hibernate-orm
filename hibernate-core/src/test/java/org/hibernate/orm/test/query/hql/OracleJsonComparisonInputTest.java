package org.hibernate.orm.test.query.hql;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;

import org.hibernate.dialect.OracleDialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;

import org.junit.jupiter.api.Test;

/// Temporary read-only input diagnostics for the Oracle 21c comparison failure.
/// Remove after the actual 21c results establish the required conversion.
///
/// @author Steve Ebersole
@RequiresDialect(value = OracleDialect.class, majorVersion = 21)
@DomainModel
@SessionFactory
class OracleJsonComparisonInputTest {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21270")
	void comparisonInputs(SessionFactoryScope scope) {
		scope.inSession( session -> session.doWork( connection -> {
			final var metadata = connection.getMetaData();
			System.out.println( "JSON_EQUAL probe database: " + metadata.getDatabaseProductVersion() );
			System.out.println( "JSON_EQUAL probe driver: " + metadata.getDriverVersion() );
			final String[] values = {
					"{}", "[1,2]", "null", "\"value\"", "true", "1e0", null, "[}",
					"{\"text\":\"" + "x".repeat( 40000 ) + "\"}"
			};
			final String[] labels = {
					"object", "array", "JSON null", "string", "boolean", "number", "SQL NULL", "malformed", "40KB object"
			};
			for ( int i = 0; i < values.length; i++ ) {
				for ( boolean blob : List.of( false, true ) ) {
					if ( !blob && values[i] != null && values[i].length() > 32767 ) {
						continue;
					}
					for ( var lhs : List.of( "?", "json(?)" ) ) {
						for ( var rhs : List.of( "?", "json(?)" ) ) {
							probe( connection, labels[i], values[i], blob, lhs, rhs );
						}
					}
				}
			}
		} ) );
	}

	private static void probe(Connection connection, String label, String value, boolean blob, String lhs, String rhs)
			throws SQLException {
		final var sql = "select case when json_equal(" + lhs + "," + rhs
				+ " error on error) then 1 else 0 end from dual";
		try ( var statement = connection.prepareStatement( sql ) ) {
			bind( statement, 1, value, blob );
			bind( statement, 2, value, blob );
			try ( var result = statement.executeQuery() ) {
				result.next();
				System.out.printf( "JSON_EQUAL probe value=%s blob=%s lhs=%s rhs=%s result=%s%n",
						label, blob, lhs, rhs, result.getObject( 1 ) );
			}
		}
		catch (SQLException error) {
			// Capture unsupported input forms as evidence without aborting the remaining probes.
			System.out.printf( "JSON_EQUAL probe value=%s blob=%s lhs=%s rhs=%s error=%d state=%s%n",
					label, blob, lhs, rhs, error.getErrorCode(), error.getSQLState() );
		}
	}

	private static void bind(PreparedStatement statement, int index, String value, boolean blob) throws SQLException {
		if ( value == null ) {
			statement.setNull( index, Types.BLOB );
		}
		else if ( blob ) {
			statement.setBlob( index, new ByteArrayInputStream( value.getBytes( StandardCharsets.UTF_8 ) ) );
		}
		else {
			statement.setBytes( index, value.getBytes( StandardCharsets.UTF_8 ) );
		}
	}
}
