// -----------------------------------------------------------------------------
//  Copyright (c) NoMercy Entertainment
//
//  Licensed under the Apache License, Version 2.0. See LICENSE for details.
//
//  SPDX-License-Identifier: Apache-2.0
// -----------------------------------------------------------------------------

package tv.nomercy.player.video.ass

// The "subtitles in time windows" contract's shared cases, copied from
// subtitle-windows.cases.json without the scripts and caps only a server needs.
// Kept as source so that every target reads the same text.
internal const val SHARED_WINDOW_CASES: String =
	"""
[
  {
    "name": "unsorted events, a comment, own format order",
    "windows": [
      {
        "from": 0,
        "answer": {
          "contract": 1, "from_ms": 0, "to_ms": 10000, "more": true, "over_cap": false,
          "events": [{ "number": 1, "start_ms": 1000, "duration_ms": 1500, "data": "1,2,Default,Ann,0,0,0,,first" }]
        }
      },
      {
        "from": 10000,
        "answer": {
          "contract": 1, "from_ms": 10000, "to_ms": 20000, "more": false, "over_cap": false,
          "events": [{ "number": 0, "start_ms": 12000, "duration_ms": 1000, "data": "0,0,Default,,0,0,0,,later, with a comma" }]
        }
      }
    ]
  },
  {
    "name": "an event that spans two windows is in both",
    "windows": [
      {
        "from": 0,
        "answer": { "contract": 1, "from_ms": 0, "to_ms": 10000, "more": false, "over_cap": false, "events": [{ "number": 0, "start_ms": 8000, "duration_ms": 4000, "data": "0,0,Default,,0,0,0,,across" }] }
      },
      {
        "from": 10000,
        "answer": { "contract": 1, "from_ms": 10000, "to_ms": 20000, "more": false, "over_cap": false, "events": [{ "number": 0, "start_ms": 8000, "duration_ms": 4000, "data": "0,0,Default,,0,0,0,,across" }] }
      },
      {
        "from": 12000,
        "answer": { "contract": 1, "from_ms": 12000, "to_ms": 22000, "more": false, "over_cap": false, "events": [] }
      }
    ]
  },
  {
    "name": "the byte cap cuts before a start time, and a moment is never split",
    "windows": [
      {
        "from": 0,
        "answer": {
          "contract": 1, "from_ms": 0, "to_ms": 7000, "more": true, "over_cap": true,
          "events": [
            { "number": 0, "start_ms": 0, "duration_ms": 30000, "data": "0,0,Default,,0,0,0,,aaaaaaaaaaaaaaaaaaaaaaaa" },
            { "number": 1, "start_ms": 0, "duration_ms": 30000, "data": "1,0,Default,,0,0,0,,bbbbbbbbbbbbbbbbbbbbbbbb" },
            { "number": 2, "start_ms": 5000, "duration_ms": 1000, "data": "2,0,Default,,0,0,0,,cccccccccc" }
          ]
        }
      }
    ]
  }
]
"""
