package org.hibernate.binder.internal;

import java.util.List;

import org.hibernate.AnnotationException;
import org.hibernate.Length;
import org.hibernate.annotations.Encrypted;
import org.hibernate.binder.AttributeBinder;
import org.hibernate.boot.internal.EncryptionIntegrator;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.model.naming.ImplicitIndexNameSource;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.encryption.internal.Ciphertext;
import org.hibernate.encryption.internal.EncryptionMapping;
import org.hibernate.engine.jdbc.Size;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.Table;
import org.hibernate.type.StandardBasicTypes;

import static org.hibernate.boot.model.process.internal.InferredBasicValueResolver.resolveSqlTypeIndicators;
import static org.hibernate.type.SqlTypes.VARBINARY;

public class EncryptedBinder implements AttributeBinder<Encrypted> {
	@Override
	public void bind(Encrypted annotation, MetadataBuildingContext context, PersistentClass entity, Property property) {
		if ( entity == null ) {
			// An attribute of an embeddable element of a collection
			throw invalid( property.getName(), "cannot belong to an element collection" );
		}
		final String role = entity.getEntityName() + "." + property.getName();
		if ( !(property.getValue() instanceof BasicValue value)
				|| value.getColumnSpan() != 1 || !(value.getColumn() instanceof Column column) ) {
			throw invalid( role, "requires a single basic column" );
		}
		if ( value.getAggregateColumn() != null ) {
			throw invalid( role, "cannot belong to an aggregate embeddable" );
		}
		if ( entity.getIdentifier().getColumns().contains( column ) || entity.getVersion() == property ) {
			throw invalid( role, "cannot be an identifier or version" );
		}
		final String indexColumnName = annotation.indexColumn();
		final boolean indexed = !indexColumnName.isEmpty();
		if ( !indexed && ( property.isNaturalIdentifier() || column.isUnique() ) ) {
			throw invalid( role, "must have an index column to be a natural id or unique" );
		}
		if ( column.getDefaultValue() != null || column.getGeneratedAs() != null
				|| property.getValueGeneratorCreator() != null ) {
			throw invalid( role, "cannot be combined with database defaults or generated values" );
		}
		final var bootstrapContext = context.getBootstrapContext();
		final var types = bootstrapContext.getTypeConfiguration();
		if ( value.getResolution() != null || value.isLob()
				|| value.getExplicitJdbcTypeAccess() != null && value.getExplicitJdbcTypeAccess().apply( types ) != null
				|| value.getExplicitJavaTypeAccess() != null && value.getExplicitJavaTypeAccess().apply( types ) != null
				|| value.getTypeName() != null
				|| value.getJpaAttributeConverterDescriptor() != null
				|| column.getCustomRead() != null || column.getCustomWrite() != null ) {
			throw invalid( role, "cannot be combined with a custom type, converter, LOB, or column transformer" );
		}
		if ( entity.getCustomSQLInsert() != null || entity.getCustomSQLUpdate() != null ) {
			throw invalid( role, "cannot be combined with custom SQL inserts or updates" );
		}
		final var javaType = value.impliedJavaType( types );
		if ( javaType != String.class && javaType != byte[].class ) {
			throw invalid( role, "requires String or byte[]" );
		}
		final var dialect = context.getMetadataCollector().getDatabase().getDialect();
		if ( !dialect.preservesTrailingZeroBytes() ) {
			throw invalid( role, "requires binary storage that preserves trailing zero bytes on " + dialect );
		}
		final boolean binary = javaType == byte[].class;
		final boolean sized = column.getSqlType() == null;
		if ( sized ) {
			final long length = column.getLength() == null ? Length.DEFAULT : column.getLength();
			// A Unicode code point occupies up to four bytes in UTF-8.
			column.setLength( Math.min( Length.LONG32, Ciphertext.length( binary ? length : 4 * length ) ) );
		}
		// Ciphertext is stored just like any other binary data of its length.
		final var binaryType = types.getBasicTypeRegistry().resolve( StandardBasicTypes.BINARY );
		final var storage = resolveSqlTypeIndicators( value, binaryType, binaryType.getJavaTypeDescriptor() );
		final int typeCode = storage.getJdbcType().getDdlTypeCode();
		column.setSqlTypeCode( typeCode );
		if ( sized ) {
			final var size = dialect.getSizeStrategy().resolveSize(
					storage.getJdbcType(),
					storage.getJavaTypeDescriptor(),
					Size.length( column.getLength() )
			);
			column.setSqlType( types.getDdlTypeRegistry().getTypeName( typeCode, size, storage ) );
		}
		final var table = value.getTable();
		final var indexColumn = indexed
				? bindIndexColumn( role, indexColumnName, value, column, table, property, context )
				: null;
		final var encryptionContext = annotation.context().isEmpty()
				? escape( table.getNameIdentifier().getCanonicalName() ) + '.' + escape( column.getCanonicalName() )
				: annotation.context();
		final var mutabilityPlanAccess = value.getExplicitMutabilityPlanAccess();
		final var mapping = new EncryptionMapping(
				entity.getEntityName(),
				types.getJavaTypeRegistry().getDescriptor( javaType ),
				mutabilityPlanAccess == null ? null : mutabilityPlanAccess.apply( types ),
				encryptionContext,
				indexColumn,
				storage,
				dialect
		);
		// Envers resolves the same type by name when building the audit mapping.
		final var type = mapping.type();
		bootstrapContext.registerAdHocBasicType( type );
		value.setExplicitTypeName( type.getName() );
		value.setExplicitMutabilityPlanAccess( ignored -> type.getMutabilityPlan() );
		EncryptionIntegrator.registerMapping( bootstrapContext, mapping );
		column.setValueTransformerFactory( mapping );
	}

	// Distinguish the column "b.c" of table "a" from the column "c" of table "a.b".
	private static String escape(String name) {
		return name.replace( "\\", "\\\\" ).replace( ".", "\\." );
	}

	/// Adds the column holding the blind index of an attribute, along with a
	/// database index, or the unique constraint of the attribute
	private static Column bindIndexColumn(
			String role,
			String name,
			BasicValue value,
			Column column,
			Table table,
			Property property,
			MetadataBuildingContext context) {
		final var collector = context.getMetadataCollector();
		final var dialect = collector.getDatabase().getDialect();
		final var types = context.getBootstrapContext().getTypeConfiguration();
		final var binaryType = types.getBasicTypeRegistry().resolve( StandardBasicTypes.BINARY );
		final var size = dialect.getSizeStrategy().resolveSize(
				binaryType.getJdbcType(),
				binaryType.getJavaTypeDescriptor(),
				Size.length( 32 )
		);
		final var indexColumn = new Column( name );
		indexColumn.setSqlTypeCode( VARBINARY );
		indexColumn.setLength( 32 );
		indexColumn.setSqlType( types.getDdlTypeRegistry().getTypeName( VARBINARY, size, null ) );
		indexColumn.setNullable( column.isNullable() );
		// The SQL type is explicit, so the value of the attribute does not determine it
		indexColumn.setValue( value );
		if ( table.getColumn( indexColumn ) != null ) {
			throw invalid( role, "has an index column '" + name + "' which is already mapped" );
		}
		table.addColumn( indexColumn );
		collector.addColumnNameBinding( table, indexColumn.getQuotedName(), indexColumn );
		column.setIndexColumn( indexColumn );
		if ( column.isUnique() ) {
			// The values are unique if their blind indexes are
			column.setUnique( false );
			indexColumn.setUnique( true );
		}
		else if ( !property.isNaturalIdentifier() ) {
			// A natural id has a unique key on the blind index instead
			final String indexName = context.getBuildingOptions().getImplicitNamingStrategy()
					.determineIndexName( new ImplicitIndexNameSource() {
						@Override
						public Identifier getTableName() {
							return table.getNameIdentifier();
						}

						@Override
						public List<Identifier> getColumnNames() {
							return List.of( indexColumn.getNameIdentifier( context ) );
						}

						@Override
						public Identifier getUserProvidedIdentifier() {
							return null;
						}

						@Override
						public MetadataBuildingContext getBuildingContext() {
							return context;
						}
					} )
					.render( dialect );
			table.getOrCreateIndex( indexName ).addColumn( indexColumn );
		}
		return indexColumn;
	}

	private static AnnotationException invalid(String role, String reason) {
		return new AnnotationException( "@Encrypted attribute '" + role + "' " + reason );
	}
}
