package org.hibernate.orm.test.type.serialization;

import java.util.Map;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.hibernate.testing.orm.junit.MetadataBuildingHelper;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.boot.pipeline.internal.settings.SessionFactorySettingsResolver;
import org.hibernate.boot.pipeline.internal.settings.ResolvedBootstrapSettings;
import org.hibernate.boot.pipeline.internal.SessionFactoryPipeline;
import org.hibernate.boot.pipeline.internal.ResolvedMappingImplementor;
import java.io.Serializable;
import java.util.List;

import org.hibernate.boot.BootLogging;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.community.dialect.InformixDialect;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.Logger;
import org.hibernate.testing.orm.junit.MessageKeyInspection;
import org.hibernate.testing.orm.junit.MessageKeyWatcher;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import static org.assertj.core.api.Assertions.assertThat;

/// Tests that values can be stored and read when serialization is not disallowed,
/// and which warnings are logged.
///
/// @author Steve Ebersole
/// @see MappingSettings#JAVA_SERIALIZATION
@Jira("https://hibernate.atlassian.net/browse/HHH-21484")
@MessageKeyInspection(messageKey = "HHH1602", logger = @Logger(loggerName = BootLogging.NAME))
public class JavaSerializationAllowedTest {

	@Test
	void runtimeWarningsBelongToEachConsumer(MessageKeyWatcher watcher) {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder().disableAutoClose()
				.applySetting( MappingSettings.JAVA_SERIALIZATION, "allow" )
				.applySetting( MappingSettings.PREFERRED_ARRAY_JDBC_TYPE, "VARBINARY" )
				.applySetting( "hibernate.hbm2ddl.auto", "none" ).build() ) {
			final var firstMetadata = MetadataBuildingHelper.buildMetadata( registry, new MappingSources().addManagedClass( Invoice.class ) );
			final var secondMetadata = MetadataBuildingHelper.buildMetadata( registry, new MappingSources().addManagedClass( Invoice.class ) );
			final var settings = SessionFactorySettingsResolver.resolve(
					new ResolvedBootstrapSettings( Map.of( MappingSettings.JAVA_SERIALIZATION, "warn" ), false ), registry
			);
			try ( var first = SessionFactoryPipeline.build( settings, ((ResolvedMappingImplementor) firstMetadata).getResolvedMapping(), registry );
					var second = SessionFactoryPipeline.build( settings, ((ResolvedMappingImplementor) secondMetadata).getResolvedMapping(), registry ) ) {
				final var before = messages( watcher, "HHH160250" ).size();
				final var sql = "select 1" + first.getJdbcServices().getDialect().getSingleRowTableSupport().getSelectOnlyFromClause()
						+ " where ? is not null";
				for ( int i = 0; i < 2; i++ ) {
					first.inTransaction( session -> session.createNativeQuery( sql, Integer.class )
							.setParameter( 1, new Other() ).getSingleResult() );
				}
				assertThat( messages( watcher, "HHH160250" ) ).hasSize( before + 1 );
				second.inTransaction( session -> session.createNativeQuery( sql, Integer.class )
						.setParameter( 1, new Other() ).getSingleResult() );
				assertThat( messages( watcher, "HHH160250" ) ).hasSize( before + 2 );
			}
		}
	}

	@Test
	@ServiceRegistry(settings = {
			@Setting(name = MappingSettings.JAVA_SERIALIZATION, value = "warn"),
			@Setting(name = MappingSettings.PREFERRED_ARRAY_JDBC_TYPE, value = "VARBINARY")
	})
	@DomainModel(annotatedClasses = Invoice.class)
	@SessionFactory
	@SkipForDialect(dialectClass = InformixDialect.class,
			reason = "Blobs are not allowed in this expression")
	void testWarn(MessageKeyWatcher watcher, SessionFactoryScope scope) {
		scope.getSessionFactory();
		assertThat( messages( watcher, "HHH160249" ) ).hasSize( 3 );
		assertThat( messages( watcher, "HHH160249" ) ).anySatisfy( message -> assertThat( message )
				.contains( "Invoice.amount'", "column 'Invoice.amount'", Amount.class.getName(), MappingSettings.JAVA_SERIALIZATION ) );
		storeAndRead( scope );
		// these types were already reported for an attribute
		assertThat( messages( watcher, "HHH160250" ) ).isEmpty();

		scope.inTransaction( session -> {
			for ( int i = 0; i < 2; i++ ) {
				session.createNativeQuery( "select id from Invoice where amount = ?", Long.class )
						.setParameter( 1, new Other() )
						.getResultList();
				session.createNativeQuery( "select id from Invoice where amount = ?", Long.class )
						.setParameter( 1, new Another() )
						.getResultList();
			}
		} );
		// one for each type
		assertThat( messages( watcher, "HHH160250" ) ).hasSize( 2 );
		assertThat( messages( watcher, "HHH160250" ).get( 0 ) ).contains( "'" + Other.class.getName() + "'" );
		assertThat( messages( watcher, "HHH160250" ).get( 1 ) ).contains( "'" + Another.class.getName() + "'" );
		scope.dropData();
	}

	@Test
	@ServiceRegistry(settings = {
			@Setting(name = MappingSettings.JAVA_SERIALIZATION, value = "allow"),
			@Setting(name = MappingSettings.PREFERRED_ARRAY_JDBC_TYPE, value = "VARBINARY")
	})
	@DomainModel(annotatedClasses = Invoice.class)
	@SessionFactory
	void testAllow(MessageKeyWatcher watcher, SessionFactoryScope scope) {
		storeAndRead( scope );
		assertThat( messages( watcher, "HHH160249" ) ).isEmpty();
		assertThat( messages( watcher, "HHH160250" ) ).isEmpty();
		scope.dropData();
	}

	private static List<String> messages(MessageKeyWatcher watcher, String key) {
		return watcher.getTriggeredMessages().stream().filter( message -> message.startsWith( key ) ).toList();
	}

	private static void storeAndRead(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var invoice = new Invoice();
			invoice.id = 1L;
			invoice.amount = new Amount( "1" );
			invoice.numbers = new int[] { 1, 2 };
			invoice.names = new String[] { "a", "b" };
			session.persist( invoice );
		} );
		scope.inTransaction( session -> {
			final var invoice = session.find( Invoice.class, 1L );
			assertThat( invoice.amount ).isEqualTo( new Amount( "1" ) );
			assertThat( invoice.numbers ).containsExactly( 1, 2 );
			assertThat( invoice.names ).containsExactly( "a", "b" );
		} );
	}

	static class Other implements Serializable {
	}

	static class Another implements Serializable {
	}

	@Entity(name = "Invoice")
	static class Invoice {
		@Id
		Long id;
		Amount amount;
		int[] numbers;
		String[] names;
	}
}
