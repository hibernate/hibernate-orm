package org.hibernate.orm.test.dialect;

import org.hibernate.boot.model.naming.internal.ColumnNameHelper;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.dialect.H2Dialect;
import org.hibernate.sql.spi.mutation.MutationOperation;
import org.hibernate.sql.spi.mutation.jdbc.MergeOperation;
import org.hibernate.sql.spi.mutation.jdbc.OptionalTableUpdateOperation;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.cfg.JdbcSettings.ALLOW_METADATA_ON_BOOT;
import static org.hibernate.cfg.JdbcSettings.DIALECT;

/// Informix does not support `text` or `byte` column values in `merge`
/// statements, so an upsert of a table with such a column falls back to an
/// update followed by an insert. The statements are only generated, and
/// never executed.
@DomainModel(annotatedClasses = {
		InformixUpsertTextColumnTest.TextItem.class,
		InformixUpsertTextColumnTest.ByteItem.class,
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
	void textColumnFallsBackFromMerge(SessionFactoryScope scope) {
		assertThat( columnType( scope, TextItem.class, "description" ) ).isEqualTo( "text" );
		assertThat( upsertOperations( scope, TextItem.class ) ).singleElement()
				.isInstanceOf( OptionalTableUpdateOperation.class );
	}

	@Test
	void byteColumnFallsBackFromMerge(SessionFactoryScope scope) {
		assertThat( columnType( scope, ByteItem.class, "content" ) ).isEqualTo( "byte" );
		assertThat( upsertOperations( scope, ByteItem.class ) ).singleElement()
				.isInstanceOf( OptionalTableUpdateOperation.class );
	}

	@Test
	void varcharColumnUsesMerge(SessionFactoryScope scope) {
		assertThat( upsertOperations( scope, VarcharItem.class ) ).singleElement()
				.isInstanceOf( MergeOperation.class );
	}

	private static String columnType(SessionFactoryScope scope, Class<?> entityClass, String columnName) {
		final var metadata = scope.getMetadataImplementor();
		return metadata.getEntityBinding( entityClass.getName() ).getTable().getColumn(
				ColumnNameHelper.physicalName( columnName, metadata.getDatabase() )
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

	@Entity(name = "TextItem")
	public static class TextItem {
		@Id
		Integer id;
		@Column(length = 100_000)
		String description;
	}

	@Entity(name = "ByteItem")
	public static class ByteItem {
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
