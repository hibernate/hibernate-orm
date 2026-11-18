package org.hibernate.orm.test.engine.jdbc.proxy;

import org.hibernate.engine.jdbc.proxy.NClobProxy;
import org.hibernate.engine.jdbc.proxy.SerializableNClobProxy;
import org.hibernate.engine.jdbc.proxy.WrappedClob;
import org.hibernate.engine.jdbc.proxy.WrappedNClob;
import org.hibernate.testing.orm.junit.JiraKey;
import org.junit.jupiter.api.Test;

import java.sql.NClob;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

@JiraKey("HHH-20835")
public class SerializableNClobProxyTest {

	@Test
	void unwrap() throws Exception {
		final NClob nclob = NClobProxy.generateProxy( "abc" );
		final NClob proxy = SerializableNClobProxy.generateProxy( nclob );
		assertSame( nclob, ( (WrappedNClob) proxy ).getWrappedNClob() );
		assertSame( nclob, ( (WrappedClob) proxy ).getWrappedClob() );
		assertEquals( 3, proxy.length() );
	}
}
