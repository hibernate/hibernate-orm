package org.hibernate.sql.ast.internal.encryption;

import java.util.ArrayList;
import java.util.List;

import jakarta.annotation.Nullable;

import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.JdbcMappingContainer;
import org.hibernate.query.sqm.produce.function.internal.PatternRenderer;
import org.hibernate.sql.ast.internal.encryption.EncryptionKeys.Request;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingExpression;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.type.StandardBasicTypes;

/// An encryption, decryption, or blind index function applied to a value,
/// rendered from an [EncryptionSupport][org.hibernate.dialect.encryption.spi.EncryptionSupport]
/// pattern, where `?1` is the value and `?2`, `?3`, and so on the key material.
record EncryptedExpression(
		Expression value,
		PatternRenderer pattern,
		List<Request> requests,
		boolean rotatingWrite,
		JdbcMappingContainer type,
		@Nullable ColumnReference rowIdentifier
) implements SelfRenderingExpression {
	@Override
	public JdbcMappingContainer getExpressionType() {
		return type;
	}

	@Override
	public void renderToSql(SqlAppender appender, SqlAstTranslator<?> walker, SessionFactoryImplementor factory) {
		// Each occurrence of the pattern has its own key parameters
		final List<Expression> arguments = new ArrayList<>( requests.size() + 2 );
		arguments.add( value );
		final var registry = factory.getTypeConfiguration().getBasicTypeRegistry();
		for ( var request : requests ) {
			final var mapping = switch ( request.material() ) {
				case BASE64_KEY -> registry.resolve( StandardBasicTypes.STRING );
				case KEY_VERSION -> registry.resolve( StandardBasicTypes.INTEGER );
				default -> registry.resolve( StandardBasicTypes.BINARY );
			};
			arguments.add( new EncryptionKeyParameter( mapping, request, rotatingWrite ) );
		}
		if ( rowIdentifier != null ) {
			arguments.add( rowIdentifier );
		}
		pattern.render( appender, arguments, walker );
	}
}
