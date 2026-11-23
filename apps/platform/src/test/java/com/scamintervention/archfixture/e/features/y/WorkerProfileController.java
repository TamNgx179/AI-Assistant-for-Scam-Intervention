package com.scamintervention.archfixture.e.features.y;

/** Violates 9e: controller in the worker role. */
@org.springframework.stereotype.Controller
@org.springframework.context.annotation.Profile("worker")
public class WorkerProfileController {
}
