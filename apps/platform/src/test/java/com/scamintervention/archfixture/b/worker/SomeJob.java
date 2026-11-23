package com.scamintervention.archfixture.b.worker;

/** Violates 9b: the worker depends on a controller. */
public class SomeJob {
    com.scamintervention.archfixture.b.features.x.XController controller;
}
