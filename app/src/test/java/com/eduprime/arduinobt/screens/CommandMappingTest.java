package com.eduprime.arduinobt.screens;

import static org.junit.Assert.assertEquals;

import android.content.SharedPreferences;

import org.junit.Test;

import java.lang.reflect.Proxy;

public class CommandMappingTest {

    /** SharedPreferences that always returns the caller's default. */
    private static final SharedPreferences DEFAULTS = (SharedPreferences) Proxy.newProxyInstance(
            SharedPreferences.class.getClassLoader(), new Class<?>[]{SharedPreferences.class},
            (p, m, a) -> a[1]);

    @Test public void speedIsOneBytePerTenPercent() {
        assertEquals('0', ControllerActivity.speedChar(0));
        assertEquals('0', ControllerActivity.speedChar(9));
        assertEquals('5', ControllerActivity.speedChar(55));
        assertEquals('9', ControllerActivity.speedChar(99));
        assertEquals('q', ControllerActivity.speedChar(100));
    }

    @Test public void tiltForwardIsTopEdgeDown() {
        assertEquals("S", ControllerActivity.tiltCommand(0f, 0f, DEFAULTS));
        assertEquals("F", ControllerActivity.tiltCommand(0f, -5f, DEFAULTS));
        assertEquals("B", ControllerActivity.tiltCommand(0f, 5f, DEFAULTS));
        assertEquals("R", ControllerActivity.tiltCommand(-5f, 0f, DEFAULTS));
        assertEquals("L", ControllerActivity.tiltCommand(5f, 0f, DEFAULTS));
    }
}
