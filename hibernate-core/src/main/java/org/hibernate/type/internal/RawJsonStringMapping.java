package org.hibernate.type.internal;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.TimeZone;

import org.hibernate.Internal;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.jdbc.LobCreator;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.type.descriptor.ParameterContext;
import org.hibernate.type.descriptor.ValueBinder;
import org.hibernate.type.descriptor.ValueExtractor;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.StringJavaType;
import org.hibernate.type.descriptor.jdbc.JdbcLiteralFormatter;
import org.hibernate.type.descriptor.jdbc.JsonJdbcType;
import org.hibernate.type.format.FormatMapper;
import org.hibernate.type.spi.TypeConfiguration;

/// Raw documents using the selected descriptor's driver endpoints and configuration.
/// Domain formatting is performed before this mapping is invoked.
///
/// @author Steve Ebersole
@Internal
public final class RawJsonStringMapping extends BasicTypeImpl<String> {
	private final ValueBinder<String> binder;
	private final ValueExtractor<String> extractor;

	public RawJsonStringMapping(JsonJdbcType descriptor) {
		super( StringJavaType.INSTANCE, descriptor );
		final var delegateBinder = descriptor.getBinder( StringJavaType.INSTANCE );
		final var delegateExtractor = descriptor.getExtractor( StringJavaType.INSTANCE );
		binder = new ValueBinder<>() {
			@Override
			public void bind(PreparedStatement statement, String value, int index, WrapperOptions options)
					throws SQLException {
				delegateBinder.bind( statement, value, index, new RawOptions( options ) );
			}

			@Override
			public void bind(
					PreparedStatement statement,
					String value,
					int index,
					WrapperOptions options,
					ParameterContext context
			) throws SQLException {
				delegateBinder.bind( statement, value, index, new RawOptions( options ), context );
			}

			@Override
			public void bind(CallableStatement statement, String value, String name, WrapperOptions options)
					throws SQLException {
				delegateBinder.bind( statement, value, name, new RawOptions( options ) );
			}

			@Override
			public Object getBindValue(String value, WrapperOptions options) throws SQLException {
				return delegateBinder.getBindValue( value, new RawOptions( options ) );
			}
		};
		extractor = new ValueExtractor<>() {
			@Override
			public String extract(ResultSet resultSet, int index, WrapperOptions options) throws SQLException {
				return delegateExtractor.extract( resultSet, index, new RawOptions( options ) );
			}

			@Override
			public String extract(CallableStatement statement, int index, WrapperOptions options) throws SQLException {
				return delegateExtractor.extract( statement, index, new RawOptions( options ) );
			}

			@Override
			public String extract(CallableStatement statement, String name, WrapperOptions options) throws SQLException {
				return delegateExtractor.extract( statement, name, new RawOptions( options ) );
			}
		};
	}

	@Override
	public ValueBinder<String> getJdbcValueBinder() {
		return binder;
	}

	@Override
	public ValueExtractor<String> getJdbcValueExtractor() {
		return extractor;
	}

	@Override
	public JdbcLiteralFormatter<String> getJdbcLiteralFormatter() {
		// Use the same raw binder when a dialect has no document literal support.
		return null;
	}

	private record RawOptions(WrapperOptions delegate) implements WrapperOptions {
		@Override
		public SharedSessionContractImplementor getSession() {
			return delegate.getSession();
		}
		@Override
		public SessionFactoryImplementor getSessionFactory() {
			return delegate.getSessionFactory();
		}
		@Override
		public Dialect getDialect() {
			return delegate.getDialect();
		}
		@Override
		public boolean useStreamForLobBinding() {
			return delegate.useStreamForLobBinding();
		}
		@Override
		public int getPreferredSqlTypeCodeForBoolean() {
			return delegate.getPreferredSqlTypeCodeForBoolean();
		}
		@Override
		public boolean useLanguageTagForLocale() {
			return delegate.useLanguageTagForLocale();
		}
		@Override
		public LobCreator getLobCreator() {
			return delegate.getLobCreator();
		}
		@Override
		public TimeZone getJdbcTimeZone() {
			return delegate.getJdbcTimeZone();
		}
		@Override
		public TypeConfiguration getTypeConfiguration() {
			return delegate.getTypeConfiguration();
		}
		@Override
		public FormatMapper getXmlFormatMapper() {
			return delegate.getXmlFormatMapper();
		}
		@Override
		public FormatMapper getJsonFormatMapper() {
			return new FormatMapper() {
				@Override
				@SuppressWarnings("unchecked")
				public <T> T fromString(CharSequence text, JavaType<T> type, WrapperOptions options) {
					return type.getJavaType() == String.class ? (T) text.toString()
							: delegate.getJsonFormatMapper().fromString( text, type, delegate );
				}

				@Override
				public <T> String toString(T value, JavaType<T> type, WrapperOptions options) {
					return type.getJavaType() == String.class ? (String) value
							: delegate.getJsonFormatMapper().toString( value, type, delegate );
				}
			};
		}
	}
}
