// Package anet adapts the two enumeration calls used by Pion to Go's public
// APIs. On Android, mobileNet supplies interface data from ConnectivityManager.
// The upstream Android adapter depends on private Go runtime symbols.
package anet

import "net"

func Interfaces() ([]net.Interface, error)                           { return net.Interfaces() }
func InterfaceAddrsByInterface(i *net.Interface) ([]net.Addr, error) { return i.Addrs() }
