package org.hibernate.orm.test.resource.transaction.jta;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.resource.transaction.backend.jta.internal.JtaTransactionAdapter;
import org.hibernate.resource.transaction.backend.jta.internal.JtaTransactionAdapterTransactionManagerImpl;
import org.hibernate.resource.transaction.backend.jta.internal.JtaTransactionAdapterUserTransactionImpl;
import org.hibernate.resource.transaction.backend.jta.internal.JtaTransactionManagerLogging;
import org.hibernate.resource.transaction.backend.jta.internal.JtaUserTransactionLogging;

import org.hibernate.testing.logger.LogInspectionHelper;
import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.transaction.Status;
import jakarta.transaction.SystemException;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.config.Configurator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.resource.transaction.backend.jta.internal.JtaTransactionManagerLogging.JTA_TRANSACTION_MANAGER_LOGGER;
import static org.hibernate.resource.transaction.backend.jta.internal.JtaUserTransactionLogging.JTA_USER_TRANSACTION_LOGGER;

/// Verifies that a skipped JTA begin or commit is reported by the logger of the
/// contract used to drive the transaction, and that the surrounding transaction
/// is left untouched.
///
/// @author Steve Ebersole
public class JtaSkipLoggingTests {
	private final List<String> managerMessages = new ArrayList<>();
	private final List<String> userMessages = new ArrayList<>();
	private Level previousManagerLevel;
	private Level previousUserLevel;

	@BeforeEach
	public void setUp() throws SystemException {
		JtaPlatformStandardTestingImpl.INSTANCE.reset();
		previousManagerLevel = LogManager.getLogger( JtaTransactionManagerLogging.NAME ).getLevel();
		previousUserLevel = LogManager.getLogger( JtaUserTransactionLogging.NAME ).getLevel();
		Configurator.setLevel( JtaTransactionManagerLogging.NAME, Level.TRACE );
		Configurator.setLevel( JtaUserTransactionLogging.NAME, Level.TRACE );
		LogInspectionHelper.registerListener(
				(level, renderedMessage, thrown) -> managerMessages.add( renderedMessage ),
				JTA_TRANSACTION_MANAGER_LOGGER
		);
		LogInspectionHelper.registerListener(
				(level, renderedMessage, thrown) -> userMessages.add( renderedMessage ),
				JTA_USER_TRANSACTION_LOGGER
		);
	}

	@AfterEach
	public void tearDown() throws SystemException {
		LogInspectionHelper.clearAllListeners( JTA_TRANSACTION_MANAGER_LOGGER );
		LogInspectionHelper.clearAllListeners( JTA_USER_TRANSACTION_LOGGER );
		Configurator.setLevel( JtaTransactionManagerLogging.NAME, previousManagerLevel );
		Configurator.setLevel( JtaUserTransactionLogging.NAME, previousUserLevel );
		JtaPlatformStandardTestingImpl.INSTANCE.reset();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	void transactionManagerAdapterReportsSkips() throws Exception {
		skipBeginAndCommit(
				new JtaTransactionAdapterTransactionManagerImpl(
						JtaPlatformStandardTestingImpl.INSTANCE.transactionManager()
				)
		);

		assertThat( managerMessages ).containsExactly(
				"ORM431101: Skipping TransactionManager.begin() since there is an active transaction",
				"ORM431102: Skipping TransactionManager.commit() since the transaction was not initiated here"
		);
		assertThat( userMessages ).isEmpty();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21498")
	void userTransactionAdapterReportsSkips() throws Exception {
		skipBeginAndCommit(
				new JtaTransactionAdapterUserTransactionImpl(
						JtaPlatformStandardTestingImpl.INSTANCE.userTransaction()
				)
		);

		assertThat( userMessages ).containsExactly(
				"ORM431401: Skipping UserTransaction.begin() since there is an active transaction",
				"ORM431402: Skipping UserTransaction.commit() since the transaction was not initiated here"
		);
		assertThat( managerMessages ).isEmpty();
	}

	private static void skipBeginAndCommit(JtaTransactionAdapter adapter) throws Exception {
		final var transactionManager = JtaPlatformStandardTestingImpl.INSTANCE.transactionManager();
		transactionManager.begin();

		adapter.begin();
		adapter.commit();

		// neither call may have touched the transaction begun outside the adapter
		assertThat( transactionManager.getStatus() ).isEqualTo( Status.STATUS_ACTIVE );
		transactionManager.rollback();
	}
}
