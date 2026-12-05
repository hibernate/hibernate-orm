package org.hibernate.binder.internal;

import org.hibernate.AnnotationException;
import org.hibernate.annotations.Encrypted;
import org.hibernate.binder.AttributeBinder;
import org.hibernate.boot.spi.MetadataBuildingContext;
import org.hibernate.engine.jdbc.Size;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.sql.ast.internal.encryption.EncryptionTransformer;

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
		if ( entity.getIdentifier().getColumns().contains( column )
				|| entity.getVersion() == property || property.isNaturalIdentifier() ) {
			throw invalid( role, "cannot be an identifier, version, or natural id" );
		}
		if ( column.getDefaultValue() != null || column.getGeneratedAs() != null
				|| property.getValueGeneratorCreator() != null ) {
			throw invalid( role, "cannot be combined with database defaults or generated values" );
		}
		final var types = context.getBootstrapContext().getTypeConfiguration();
		if ( value.getResolution() != null || value.isLob()
				|| value.getExplicitJdbcTypeAccess() != null && value.getExplicitJdbcTypeAccess().apply( types ) != null
				|| value.getExplicitJavaTypeAccess() != null && value.getExplicitJavaTypeAccess().apply( types ) != null
				|| value.getTypeName() != null
				|| value.getJpaAttributeConverterDescriptor() != null
				|| column.getCustomRead() != null || column.getCustomWrite() != null || column.isUnique() ) {
			throw invalid( role, "cannot be combined with a custom type, converter, LOB, column transformer, or unique column" );
		}
		if ( entity.getCustomSQLInsert() != null || entity.getCustomSQLUpdate() != null ) {
			throw invalid( role, "cannot be combined with custom SQL inserts or updates" );
		}
		final var javaType = value.impliedJavaType( context.getBootstrapContext().getTypeConfiguration() );
		if ( javaType != String.class && javaType != byte[].class ) {
			throw invalid( role, "requires String or byte[]" );
		}
		final var dialect = context.getMetadataCollector().getDatabase().getDialect();
		final var support = dialect.getEncryptionSupport();
		if ( support == null ) {
			throw invalid( role, "is not supported by " + dialect );
		}
		final var key = context.getBootstrapContext().getEncryptionKey();
		// The JDBC type describes the plaintext, the column the ciphertext
		final int columnTypeCode = support.getColumnTypeCode();
		column.setSqlTypeCode( columnTypeCode );
		if ( column.getSqlType() == null ) {
			column.setSqlType( types.getDdlTypeRegistry().getTypeName( columnTypeCode,
					Size.length( dialect.getTypeSizingProfile().maxVarbinaryLength() ), null ) );
		}
		column.setValueTransformer( new EncryptionTransformer( support, key, javaType == byte[].class, types ) );
	}

	private static AnnotationException invalid(String role, String reason) {
		return new AnnotationException( "@Encrypted attribute '" + role + "' " + reason );
	}
}
