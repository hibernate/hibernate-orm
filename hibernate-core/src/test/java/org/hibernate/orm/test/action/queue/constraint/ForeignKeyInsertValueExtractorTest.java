package org.hibernate.orm.test.action.queue.constraint;

import java.util.List;

import org.hibernate.action.queue.internal.constraint.Deferrability;
import org.hibernate.action.queue.internal.constraint.ForeignKey;
import org.hibernate.action.queue.internal.constraint.ForeignKeyValueExtractor;
import org.hibernate.action.queue.spi.meta.ColumnDescriptor;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.internal.SelectableMappingsImpl;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.type.descriptor.java.UUIDJavaType;
import org.hibernate.type.descriptor.jdbc.UUIDJdbcType;
import org.hibernate.type.internal.BasicTypeImpl;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@JiraKey("HHH-21365")
public class ForeignKeyInsertValueExtractorTest {
	@Test
	void unknownJdbcDescriptorDoesNotProveAnEmptyReferenceSet() {
		final var standard = new BasicTypeImpl<>( UUIDJavaType.INSTANCE, UUIDJdbcType.INSTANCE );
		// The same Java type alone is insufficient: the JDBC descriptor is not a known binder.
		final var unrecognized = new BasicTypeImpl<>( UUIDJavaType.INSTANCE, new UUIDJdbcType() );
		final var extractor = new ForeignKeyValueExtractor( null );

		final var known = foreignKey( standard, standard );
		assertThat( extractor.extractInsertedKeyValues( known, List.of() ) ).isNotNull().isEmpty();
		assertThat( extractor.extractInsertedTargetValues( known, List.of() ) ).isNotNull().isEmpty();

		for ( var unknown : List.of( foreignKey( unrecognized, standard ),
				foreignKey( standard, unrecognized ), foreignKey( unrecognized, unrecognized ) ) ) {
			assertThat( extractor.extractInsertedKeyValues( unknown, List.of() ) ).isNull();
			assertThat( extractor.extractInsertedTargetValues( unknown, List.of() ) ).isNull();
		}
	}

	private static ForeignKey foreignKey(JdbcMapping keyMapping, JdbcMapping targetMapping) {
		return new ForeignKey(
				"child",
				"parent",
				new SelectableMappingsImpl( new SelectableMapping[] { column( "child", "parent_id", keyMapping ) } ),
				new SelectableMappingsImpl( new SelectableMapping[] { column( "parent", "id", targetMapping ) } ),
				ForeignKey.TargetType.PRIMARY_KEY,
				true,
				true,
				Deferrability.NOT_DEFERRABLE
		);
	}

	private static ColumnDescriptor column(String table, String name, JdbcMapping mapping) {
		return new ColumnDescriptor( name, name, table, mapping, null, null, null, null, null, null,
				false, true, true, true, false );
	}
}
