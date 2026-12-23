package org.hibernate.community.dialect.function;

import java.util.List;

import org.hibernate.dialect.function.FormatFunction;
import org.hibernate.metamodel.model.domain.ReturnableType;
import org.hibernate.query.spi.QueryEngine;
import org.hibernate.query.sqm.function.AbstractSqmFunctionDescriptor;
import org.hibernate.query.sqm.function.SelfRenderingSqmFunction;
import org.hibernate.query.sqm.spi.SqmExpressible;
import org.hibernate.query.sqm.tree.spi.SqmTypedNode;
import org.hibernate.type.descriptor.java.TemporalJavaType;
import org.hibernate.type.spi.TypeConfiguration;

import jakarta.annotation.Nullable;
import jakarta.persistence.TemporalType;

/// CUBRID formats a `TIME` only with `time_format()` and a `DATE` only with `date_format()`.
/// Its `to_char()` takes both, but pads day and month names with blanks and rejects a `DATE`
/// with time fields.
public class CUBRIDFormatFunction extends AbstractSqmFunctionDescriptor {

	private final FormatFunction dateFormat;
	private final FormatFunction timeFormat;

	public CUBRIDFormatFunction(TypeConfiguration typeConfiguration) {
		this(
				new FormatFunction( "date_format", typeConfiguration ),
				new FormatFunction( "time_format", typeConfiguration )
		);
	}

	private CUBRIDFormatFunction(FormatFunction dateFormat, FormatFunction timeFormat) {
		super(
				"format",
				dateFormat.getArgumentsValidator(),
				dateFormat.getReturnTypeResolver(),
				dateFormat.getArgumentTypeResolver()
		);
		this.dateFormat = dateFormat;
		this.timeFormat = timeFormat;
	}

	@Override
	protected <T> SelfRenderingSqmFunction<T> generateSqmFunctionExpression(
			List<? extends SqmTypedNode<?>> arguments,
			@Nullable ReturnableType<T> impliedResultType,
			QueryEngine queryEngine) {
		final FormatFunction formatFunction = isTime( arguments.get( 0 ) ) ? timeFormat : dateFormat;
		return formatFunction.generateSqmExpression( arguments, impliedResultType, queryEngine );
	}

	@SuppressWarnings("deprecation")
	private static boolean isTime(SqmTypedNode<?> datetime) {
		final SqmExpressible<?> type = datetime.getExpressible();
		return type != null
			&& type.getRelationalJavaType() instanceof TemporalJavaType<?> javaType
			&& javaType.getPrecision() == TemporalType.TIME;
	}

	@Override
	public String getArgumentListSignature() {
		return dateFormat.getArgumentListSignature();
	}
}
