package org.hibernate.binder.internal;

import java.util.List;

import org.hibernate.AnnotationException;
import org.hibernate.Length;
import org.hibernate.annotations.Encrypted;
import org.hibernate.annotations.JavaType;
import org.hibernate.annotations.JdbcType;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.boot.mapping.spi.MappingRole;
import org.hibernate.boot.mapping.internal.context.BindingState;
import org.hibernate.boot.model.naming.internal.ConstraintNamingHelper;
import org.hibernate.boot.model.naming.internal.ImplicitNamingContextImpl;
import org.hibernate.boot.model.naming.internal.PhysicalNamingStrategyHelper;
import org.hibernate.boot.model.naming.spi.IndexNamingInput;
import org.hibernate.boot.model.naming.spi.IndexTermNamingInput;
import org.hibernate.boot.model.naming.spi.NamedTableNamingInput;
import org.hibernate.boot.model.naming.spi.NamingNamePair;
import org.hibernate.boot.internal.EncryptionIntegrator;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.encryption.internal.Ciphertext;
import org.hibernate.encryption.internal.EncryptionMapping;
import org.hibernate.engine.jdbc.Size;
import org.hibernate.mapping.NamedTable;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.PhysicalTable;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.Table;
import org.hibernate.type.StandardBasicTypes;
import org.hibernate.models.spi.MemberDetails;

import static org.hibernate.boot.model.process.internal.InferredBasicValueResolver.resolveSqlTypeIndicators;
import static org.hibernate.type.SqlTypes.VARBINARY;

/// Binds an attribute annotated [Encrypted].
///
/// The binding needs the dialect, the type configuration, the encryption key,
/// and the naming strategies, none of which is exposed to an
/// [org.hibernate.binder.AttributeBinder]. So, like the binding of
/// [org.hibernate.annotations.TenantId], this is an internal mapping operation
/// which runs along with the custom attribute binders, after the property and
/// the shape of its value are materialized, and before the value is resolved.
public class EncryptedBinder {
	public static void bind(
			Encrypted annotation,
			MemberDetails member,
			PersistentClass entity,
			Property property,
			BindingState bindingState) {
		final var context = bindingState.getMetadataBuildingContext();
		final var mappingRole = property.getMappingRole();
		if ( entity == null
				|| mappingRole != null && mappingRole.getRootKind() == MappingRole.RootKind.COLLECTION ) {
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
		final var types = context.getBootstrapContext().getTypeConfiguration();
		final var details = bindingState.getBasicValueResolutionDetails( value );
		if ( value.getResolution() != null || value.isLob()
				// An explicit JDBC type or Java type is only applied when the value is resolved
				|| member.locateAnnotationUsage( JdbcType.class, context.getModelsContext() ) != null
				|| member.locateAnnotationUsage( JdbcTypeCode.class, context.getModelsContext() ) != null
				|| member.locateAnnotationUsage( JavaType.class, context.getModelsContext() ) != null
				|| value.getExplicitCustomType() != null
				|| value.getExplicitJdbcTypeCode() != null
				|| details != null && ( details.explicitJavaType() != null || details.explicitJdbcType() != null
						|| details.getConfiguredJdbcTypeCode() != null || details.getExplicitTypeName() != null
						|| details.getAttributeConverterDescriptor() != null )
				|| value.getTypeName() != null
				|| value.getJpaAttributeConverterDescriptor() != null
				|| column.getCustomRead() != null || column.getCustomWrite() != null ) {
			throw invalid( role, "cannot be combined with a custom type, converter, LOB, or column transformer" );
		}
		if ( entity.getCustomSQLInsert() != null || entity.getCustomSQLUpdate() != null ) {
			throw invalid( role, "cannot be combined with custom SQL inserts or updates" );
		}
		final var javaType = value.impliedJavaType( types, context.getClassLoaderService() );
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
			final var size = Size.length( column.getLength() );
			column.setSqlType( types.getDdlTypeRegistry().getTypeName( typeCode, size, storage ) );
		}
		final var table = value.getColumnContainer().requireTable();
		final var indexColumn = indexed
				? bindIndexColumn( role, indexColumnName, value, column, table, property, context )
				: null;
		final String encryptionContext;
		if ( annotation.context().isEmpty() ) {
			final var tableName = PhysicalNamingStrategyHelper.physicalIdentifier( ( (NamedTable) table ).getPhysicalName().objectName() );
			final var columnName = PhysicalNamingStrategyHelper.physicalIdentifier( column.getPhysicalName() );
			encryptionContext = escape( tableName.getCanonicalName() ) + '.' + escape( columnName.getCanonicalName() );
		}
		else {
			encryptionContext = annotation.context();
		}
		final var mapping = new EncryptionMapping(
				entity.getEntityName(),
				binary,
				encryptionContext,
				indexColumn,
				storage,
				dialect
		);
		value.setExplicitJdbcTypeAccess( ignored -> mapping.jdbcType() );
		EncryptionIntegrator.registerMapping( context.getBootstrapContext(), mapping );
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
		final var database = collector.getDatabase();
		final var logicalName = database.toLogicalName( name );
		final var indexColumn = new Column(
				PhysicalNamingStrategyHelper.resolve(
						logicalName,
						database.getJdbcEnvironment(),
						context.getBuildingPlan().getPhysicalNamingStrategy()::toPhysicalColumnName,
						"column",
						false
				)
		);
		indexColumn.setSqlTypeCode( VARBINARY );
		indexColumn.setLength( 32 );
		indexColumn.setSqlType( context.getBootstrapContext().getTypeConfiguration().getDdlTypeRegistry()
				.getTypeName( VARBINARY, Size.length( 32 ), null ) );
		indexColumn.setNullable( column.isNullable() );
		// The SQL type is explicit, so the value of the attribute does not determine it
		indexColumn.setValue( value );
		if ( table.getColumn( indexColumn ) != null ) {
			throw invalid( role, "has an index column '" + name + "' which is already mapped" );
		}
		table.addColumn( indexColumn );
		collector.addColumnNameBinding( table, name, indexColumn );
		column.setIndexColumn( indexColumn );
		if ( column.isUnique() ) {
			// The values are unique if their blind indexes are
			column.setUnique( false );
			indexColumn.setUnique( true );
		}
		else if ( !property.isNaturalIdentifier() && table instanceof PhysicalTable physicalTable ) {
			// A natural id has a unique key on the blind index instead
			final var logicalIndexName = context.getBuildingPlan().getImplicitNamingStrategy()
					.determineIndexName(
							new IndexNamingInput(
									new NamedTableNamingInput(
											new NamingNamePair(
													collector.getRelationalModelCorrespondences().tableName( table ),
													physicalTable.getPhysicalName().objectName()
											)
									),
									List.of(
											new IndexTermNamingInput.ColumnTerm(
													new NamingNamePair( logicalName, indexColumn.getPhysicalName() ),
													name,
													IndexTermNamingInput.Order.UNSPECIFIED
											)
									),
									false,
									null,
									null
							),
							ImplicitNamingContextImpl.from( context )
					);
			final String indexName = ConstraintNamingHelper.resolveLogical(
					logicalIndexName,
					ConstraintNamingHelper.Kind.INDEX,
					context
			);
			physicalTable.getOrCreateIndex( indexName ).addColumn( indexColumn );
		}
		return indexColumn;
	}

	private static AnnotationException invalid(String role, String reason) {
		return new AnnotationException( "@Encrypted attribute '" + role + "' " + reason );
	}
}
