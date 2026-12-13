package org.hibernate.orm.test.mapping.collections.ordering;

import java.util.Set;

import org.hibernate.query.SyntaxException;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@DomainModel( xmlMappings = "org/hibernate/orm/test/mapping/collections/ordering/invalid-order-by.orm.xml" )
@JiraKey( "HHH-21301" )
class OrderBySyntaxExceptionTest {

	@Test
	void testSyntaxExceptionIsReportedDirectly(DomainModelScope scope) {
		final var exception = assertThrows( SyntaxException.class, () -> {
			try (var sessionFactory = SessionFactoryUtil.buildSessionFactory( scope.getDomainModel() )) {
				// Close the factory if initialization unexpectedly succeeds.
			}
		} );
		assertThat( exception.getQueryString() )
				.isEqualTo( "SUBSTRING(teamTypeCode, 1, 1) ASC, CASE WHEN teamTypeCode = 'A' THEN 0 ELSE 1 END" );
		assertThat( exception.getMessage() ).contains( "At 1:", "token 'WHEN'", exception.getQueryString() );
	}

	public static class Club {
		long id;
		Set<Team> teams;
	}

	public static class Team {
		long id;
		String teamTypeCode;
	}
}
