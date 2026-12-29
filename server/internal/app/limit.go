package app

import (
	"sync"
	"time"
)

// limiter is a small token bucket per key.
type limiter struct {
	mu      sync.Mutex
	perMin  float64
	buckets map[string]*bucket
	now     func() time.Time
}

type bucket struct {
	tokens float64
	last   time.Time
}

const maxBuckets = 10_000

func newLimiter(perMinute int) *limiter {
	return &limiter{perMin: float64(perMinute), buckets: map[string]*bucket{}, now: time.Now}
}

func (l *limiter) allow(key string) bool {
	l.mu.Lock()
	defer l.mu.Unlock()
	t := l.now()
	b := l.buckets[key]
	if b == nil {
		if len(l.buckets) >= maxBuckets {
			// Idle buckets are full again, so they carry no information.
			for k, v := range l.buckets {
				if t.Sub(v.last) > time.Minute {
					delete(l.buckets, k)
				}
			}
			if len(l.buckets) >= maxBuckets {
				return false
			}
		}
		b = &bucket{tokens: l.perMin, last: t}
		l.buckets[key] = b
	}
	b.tokens = min(l.perMin, b.tokens+t.Sub(b.last).Minutes()*l.perMin)
	b.last = t
	if b.tokens < 1 {
		return false
	}
	b.tokens--
	return true
}
