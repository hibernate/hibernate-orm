package org.hibernate.orm.test.sql.exec.spi;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;

import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.sql.exec.spi.JdbcParameterBinder;
import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class JdbcParameterBinderTests {
	@ParameterizedTest
	@ValueSource(ints = { 0, 3 })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void bindsEachSessionParameterAtItsJdbcPosition(int offset) throws SQLException {
		final var statement = mock( PreparedStatement.class );
		final var session = mock( SharedSessionContractImplementor.class );
		final var sessionBinder = mock( JdbcParameterBinder.class );
		final var ordinaryBinder = mock( JdbcParameterBinder.class );
		when( sessionBinder.isSessionBound() ).thenReturn( true );

		final int bound = JdbcParameterBinder.bindSessionValues(
				statement,
				List.of( ordinaryBinder, sessionBinder, ordinaryBinder, sessionBinder ),
				offset,
				session
		);

		assertThat( bound ).isEqualTo( 2 );
		verify( sessionBinder ).bindSessionValue( statement, offset + 2, session );
		verify( sessionBinder ).bindSessionValue( statement, offset + 4, session );
		verify( sessionBinder, times( 2 ) ).isSessionBound();
		verify( ordinaryBinder, times( 2 ) ).isSessionBound();
		verifyNoMoreInteractions( ordinaryBinder, sessionBinder );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void noSessionParameters() {
		final var statement = mock( PreparedStatement.class );
		final var session = mock( SharedSessionContractImplementor.class );

		assertThat( JdbcParameterBinder.bindSessionValues( statement, List.of(), 0, session ) ).isZero();
		assertThat( JdbcParameterBinder.bindSessionValues( statement, List.of( JdbcParameterBinder.NOOP ), 2, session ) )
				.isZero();
		verifyNoInteractions( statement, session );
	}
}
