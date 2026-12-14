import { z } from "zod";

/**
 * Characters that change how surrounding text is displayed without being seen:
 * control characters, bidirectional overrides and isolates (which can make
 * "Bob‮evil" render reversed), and zero-width characters (which let two names
 * look identical). Names are shown to other people, so they must render as typed.
 */
const INVISIBLE_OR_CONTROL = /[\u0000-\u001F\u007F-\u009F​-‏‪-‮⁠-⁤⁦-⁩﻿]/;

export const displayName = z
  .string()
  .trim()
  .min(1, "This can't be empty.")
  .max(60)
  .refine((value) => !INVISIBLE_OR_CONTROL.test(value), "Use letters, numbers, spaces and punctuation only.");
