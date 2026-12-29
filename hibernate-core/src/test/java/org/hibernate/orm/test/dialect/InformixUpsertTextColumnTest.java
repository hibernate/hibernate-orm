package org.hibernate.orm.test.dialect;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.dialect.H2Dialect;
import org.hibernate.sql.spi.mutation.MutationOperation;
import org.hibernate.sql.spi.mutation.jdbc.MergeOperation;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.cfg.JdbcSettings.ALLOW_METADATA_ON_BOOT;
import static org.hibernate.cfg.JdbcSettings.DIALECT;

/// The `clob` and `blob` columns which the Informix dialect produces for
/// long character and binary data are supported in `merge` statements, so
/// an upsert of a table with such a column uses `merge`. The statements are
/// only generated, and never executed.
@DomainModel(annotatedClasses = {
		InformixUpsertTextColumnTest.ClobItem.class,
		InformixUpsertTextColumnTest.BlobItem.class,
		InformixUpsertTextColumnTest.VarcharItem.class
})
@RequiresDialect(H2Dialect.class)
@ServiceRegistry(settings = {
		@Setting(name = DIALECT, value = "org.hibernate.community.dialect.InformixDialect"),
		@Setting(name = ALLOW_METADATA_ON_BOOT, value = "false")
})
@SessionFactory(exportSchema = false)
public class InformixUpsertTextColumnTest {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21490")
	void clobColumnUsesMerge(SessionFactoryScope scope) {
		assertThat( columnType( scope, ClobItem.class, "description" ) ).isEqualTo( "clob" );
		assertThat( upsertOperations( scope, ClobItem.class ) ).singleElement()
				.isInstanceOf( MergeOperation.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21490")
	void blobColumnUsesMerge(SessionFactoryScope scope) {
		assertThat( columnType( scope, BlobItem.class, "content" ) ).isEqualTo( "blob" );
		assertThat( upsertOperations( scope, BlobItem.class ) ).singleElement()
				.isInstanceOf( MergeOperation.class );
	}

	@Test
	void varcharColumnUsesMerge(SessionFactoryScope scope) {
		assertThat( upsertOperations( scope, VarcharItem.class ) ).singleElement()
				.isInstanceOf( MergeOperation.class );
	}

	private static String columnType(SessionFactoryScope scope, Class<?> entityClass, String columnName) {
		final var metadata = scope.getMetadataImplementor();
		return metadata.getEntityBinding( entityClass.getName() ).getTable().getColumn(
				new org.hibernate.mapping.Column( columnName )
		).getSqlType( metadata );
	}

	private static List<MutationOperation> upsertOperations(SessionFactoryScope scope, Class<?> entityClass) {
		final var operations = new ArrayList<MutationOperation>();
		scope.getSessionFactory().getMappingMetamodel()
				.getEntityDescriptor( entityClass )
				.getMergeCoordinator()
				.getStaticMutationOperationGroup()
				.forEachOperation( (position, operation) -> operations.add( operation ) );
		return operations;
	}

	@Entity(name = "ClobItem")
	public static class ClobItem {
		@Id
		Integer id;
		@Column(length = 100_000)
		String description;
	}

	@Entity(name = "BlobItem")
	public static class BlobItem {
		@Id
		Integer id;
		byte[] content;
	}

	@Entity(name = "VarcharItem")
	public static class VarcharItem {
		@Id
		Integer id;
		String name;
	}
}
